const { spawn } = require("child_process");
const { chromium } = require("playwright");
const { WebSocketServer } = require("ws");

const CONTROL_PORT = Number(process.env.CONTROL_PORT || 8765);
const STREAM_PORT = Number(process.env.STREAM_PORT || 8766);
const WIDTH = 1280;
const HEIGHT = 720;

async function main() {
  const browser = await chromium.connectOverCDP("http://127.0.0.1:9222");
  const context = browser.contexts()[0] || await browser.newContext({ viewport: { width: WIDTH, height: HEIGHT } });
  const page = context.pages()[0] || await context.newPage();
  await page.setViewportSize({ width: WIDTH, height: HEIGHT });

  // Control WebSocket (Forge Server -> Headless Chrome)
  const controlWss = new WebSocketServer({ host: "127.0.0.1", port: CONTROL_PORT });
  console.log(`[SyncScreen] Control WS listening on ws://127.0.0.1:${CONTROL_PORT}`);

  controlWss.on("connection", (ws) => {
    console.log("[SyncScreen] Forge server connected to control WS");
    ws.on("message", async (raw) => {
      try {
        const msg = JSON.parse(raw.toString());
        switch (msg.type) {
          case "navigate": {
            let url = String(msg.url || "").trim();
            if (!url) break;
            if (!/^https?:\/\//i.test(url)) url = "https://" + url;
            await page.goto(url, { waitUntil: "domcontentloaded" });
            break;
          }
          case "click": {
            const px = Math.max(0, Math.min(WIDTH - 1, Math.round((msg.nx ?? 0.5) * WIDTH)));
            const py = Math.max(0, Math.min(HEIGHT - 1, Math.round((msg.ny ?? 0.5) * HEIGHT)));
            await page.mouse.click(px, py);
            break;
          }
          case "scroll":
            await page.mouse.wheel(0, Number(msg.dy || 240));
            break;
          case "type":
            if (msg.text) await page.keyboard.type(String(msg.text));
            break;
          case "key":
            if (msg.key) await page.keyboard.press(String(msg.key));
            break;
          case "back":
            await page.goBack({ waitUntil: "domcontentloaded" }).catch(() => {});
            break;
          case "reload":
            await page.reload({ waitUntil: "domcontentloaded" }).catch(() => {});
            break;
        }
      } catch (err) {
        console.error("[SyncScreen] Input error:", err.message);
      }
    });
  });

  // Out-of-band 60 FPS Video + 48kHz Audio Stream WebSocket (VPS -> Clients directly)
  const streamWss = new WebSocketServer({ host: "0.0.0.0", port: STREAM_PORT });
  const viewers = new Set();
  console.log(`[SyncScreen] 60fps A/V Stream WS listening on ws://0.0.0.0:${STREAM_PORT}`);

  streamWss.on("connection", (ws) => {
    viewers.add(ws);
    console.log(`[SyncScreen] Viewer connected (${viewers.size} active)`);
    ws.on("close", () => viewers.delete(ws));
  });

  function broadcastPacket(typeByte, payload) {
    if (viewers.size === 0) return;
    const packet = Buffer.allocUnsafe(1 + payload.length);
    packet[0] = typeByte;
    payload.copy(packet, 1);
    for (const ws of viewers) {
      if (ws.readyState === 1 && ws.bufferedAmount < 1024 * 1024) {
        ws.send(packet);
      }
    }
  }

  // 1. FFmpeg 30 FPS x11grab MJPEG stream (low latency, zero queue buildup)
  const vProc = spawn("ffmpeg", [
    "-loglevel", "error",
    "-f", "x11grab",
    "-video_size", `${WIDTH}x${HEIGHT}`,
    "-framerate", "30",
    "-i", ":99",
    "-f", "image2pipe",
    "-vcodec", "mjpeg",
    "-q:v", "6",
    "pipe:1"
  ]);

  let vBuf = Buffer.alloc(0);
  const SOI = Buffer.from([0xff, 0xd8]);
  const EOI = Buffer.from([0xff, 0xd9]);

  vProc.stdout.on("data", (chunk) => {
    vBuf = Buffer.concat([vBuf, chunk]);
    while (true) {
      const start = vBuf.indexOf(SOI);
      if (start === -1) {
        vBuf = Buffer.alloc(0);
        break;
      }
      const end = vBuf.indexOf(EOI, start + 2);
      if (end === -1) {
        if (start > 0) vBuf = vBuf.subarray(start);
        break;
      }
      const frame = vBuf.subarray(start, end + 2);
      vBuf = vBuf.subarray(end + 2);
      broadcastPacket(0x01, frame);
    }
  });

  // 2. FFmpeg 48kHz Stereo 16-bit PCM Audio from PulseAudio BrowserAudio.monitor
  const aProc = spawn("ffmpeg", [
    "-loglevel", "error",
    "-f", "pulse",
    "-i", "BrowserAudio.monitor",
    "-ac", "2",
    "-ar", "48000",
    "-f", "s16le",
    "pipe:1"
  ]);

  let aBuf = Buffer.alloc(0);
  const AUDIO_CHUNK_BYTES = 3840; // 20ms of 48kHz stereo 16-bit PCM

  aProc.stdout.on("data", (chunk) => {
    aBuf = Buffer.concat([aBuf, chunk]);
    while (aBuf.length >= AUDIO_CHUNK_BYTES) {
      const slice = aBuf.subarray(0, AUDIO_CHUNK_BYTES);
      aBuf = aBuf.subarray(AUDIO_CHUNK_BYTES);
      broadcastPacket(0x02, slice);
    }
  });
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
