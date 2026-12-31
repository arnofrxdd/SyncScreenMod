const { spawn } = require("child_process");
const dgram = require("dgram");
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

  const streamWss = new WebSocketServer({ host: "0.0.0.0", port: STREAM_PORT });
  const viewers = new Set();
  let lastSpsPps = null; // Cache SPS/PPS so new viewers can decode immediately
  console.log(`[SyncScreen] Parsec-Style 60fps H.264 Stream WS listening on ws://0.0.0.0:${STREAM_PORT}`);

  streamWss.on("connection", (ws) => {
    viewers.add(ws);
    console.log(`[SyncScreen] Viewer connected (${viewers.size} active)`);
    if (lastSpsPps && ws.readyState === 1) {
      const pkt = Buffer.allocUnsafe(1 + lastSpsPps.length);
      pkt[0] = 0x04;
      lastSpsPps.copy(pkt, 1);
      ws.send(pkt);
    }
    ws.on("close", () => viewers.delete(ws));
  });

  function broadcastPacket(typeByte, payload) {
    if (viewers.size === 0) return;
    const packet = Buffer.allocUnsafe(1 + payload.length);
    packet[0] = typeByte;
    payload.copy(packet, 1);
    for (const ws of viewers) {
      if (ws.readyState === 1 && ws.bufferedAmount < 128 * 1024) {
        ws.send(packet);
      }
    }
  }

  // 1. FFmpeg 60 FPS x11grab -> H.264 Baseline Zero-Latency Annex-B stream
  const vProc = spawn("ffmpeg", [
    "-loglevel", "error",
    "-fflags", "nobuffer",
    "-flags", "low_delay",
    "-thread_queue_size", "2",
    "-f", "x11grab",
    "-video_size", `${WIDTH}x${HEIGHT}`,
    "-framerate", "60",
    "-i", ":99",
    "-c:v", "libx264",
    "-threads", "4",
    "-preset", "ultrafast",
    "-tune", "zerolatency",
    "-profile:v", "baseline",
    "-pix_fmt", "yuv420p",
    "-g", "120",
    "-bf", "0",
    "-b:v", "2500k",
    "-maxrate", "3000k",
    "-bufsize", "3000k",
    "-f", "h264",
    "pipe:1"
  ]);

  // Split H.264 Annex-B stream by 0x00000001 start codes and batch into Access Units (frames)
  let h264Buf = Buffer.alloc(0);
  const START_CODE = Buffer.from([0x00, 0x00, 0x00, 0x01]);
  let pendingAu = [];
  let sps = null;
  let pps = null;

  vProc.stdout.on("data", (chunk) => {
    h264Buf = Buffer.concat([h264Buf, chunk]);
    while (true) {
      const idx1 = h264Buf.indexOf(START_CODE);
      if (idx1 === -1) break;
      const idx2 = h264Buf.indexOf(START_CODE, idx1 + 4);
      if (idx2 === -1) {
        if (idx1 > 0) h264Buf = h264Buf.subarray(idx1);
        break;
      }

      const nalWithStart = h264Buf.subarray(idx1, idx2);
      h264Buf = h264Buf.subarray(idx2);

      const nalType = nalWithStart[4] & 0x1F;
      if (nalType === 7) {
        sps = Buffer.from(nalWithStart);
      } else if (nalType === 8) {
        pps = Buffer.from(nalWithStart);
        if (sps && pps) {
          lastSpsPps = Buffer.concat([sps, pps]);
        }
      }

      pendingAu.push(nalWithStart);
      // Slice NALs (1 = non-IDR, 5 = IDR keyframe) complete a frame
      if (nalType === 1 || nalType === 5) {
        const frameBuf = Buffer.concat(pendingAu);
        pendingAu = [];
        broadcastPacket(0x04, frameBuf);
      }
    }
  });

  // 2. FFmpeg 48kHz Stereo Opus Audio via localhost RTP (1 UDP packet = 1 Opus frame)
  const opusSock = dgram.createSocket("udp4");
  opusSock.on("message", (msg) => {
    if (msg.length <= 12) return;
    const csrcCount = msg[0] & 0x0F;
    const hasExt = (msg[0] & 0x10) !== 0;
    let offset = 12 + csrcCount * 4;
    if (hasExt && msg.length >= offset + 4) {
      const extLen = msg.readUInt16BE(offset + 2) * 4;
      offset += 4 + extLen;
    }
    if (offset < msg.length) {
      broadcastPacket(0x05, msg.subarray(offset));
    }
  });
  opusSock.bind(18767, "127.0.0.1", () => {
    spawn("ffmpeg", [
      "-loglevel", "error",
      "-fflags", "nobuffer",
      "-thread_queue_size", "8",
      "-f", "pulse",
      "-i", "BrowserAudio.monitor",
      "-ac", "2",
      "-ar", "48000",
      "-c:a", "libopus",
      "-b:a", "96k",
      "-application", "lowdelay",
      "-frame_duration", "20",
      "-f", "rtp",
      "rtp://127.0.0.1:18767"
    ], {
      env: { ...process.env, PULSE_LATENCY_MSEC: "20" }
    });
  });
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
