const { spawn } = require("child_process");
const { chromium } = require("playwright");
const { WebSocketServer } = require("ws");
const sharp = require("sharp");

const CONTROL_PORT = Number(process.env.CONTROL_PORT || 8765);
const STREAM_PORT = Number(process.env.STREAM_PORT || 8766);
const WIDTH = 1280;
const HEIGHT = 720;
const TILE_SIZE = 80; // 16 x 9 = 144 tiles
const COLS = WIDTH / TILE_SIZE;
const ROWS = HEIGHT / TILE_SIZE;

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
  let forceFullKeyframe = false;
  console.log(`[SyncScreen] noVNC-style Dirty-Tile Stream WS listening on ws://0.0.0.0:${STREAM_PORT}`);

  streamWss.on("connection", (ws) => {
    viewers.add(ws);
    forceFullKeyframe = true; // Send all tiles to new viewer
    console.log(`[SyncScreen] Viewer connected (${viewers.size} active)`);
    ws.on("close", () => viewers.delete(ws));
  });

  function broadcastRaw(packet) {
    for (const ws of viewers) {
      if (ws.readyState === 1 && ws.bufferedAmount < 1024 * 1024) {
        ws.send(packet);
      }
    }
  }

  // 1. FFmpeg raw RGB24 capture at 30 FPS for ultra-fast dirty-tile diffing
  const FRAME_BYTES = WIDTH * HEIGHT * 3;
  const vProc = spawn("ffmpeg", [
    "-loglevel", "error",
    "-f", "x11grab",
    "-video_size", `${WIDTH}x${HEIGHT}`,
    "-framerate", "30",
    "-i", ":99",
    "-f", "rawvideo",
    "-pix_fmt", "rgb24",
    "pipe:1"
  ]);

  let vBuf = Buffer.alloc(0);
  let prevFrame = null;
  let encoding = false;
  let latestFrame = null;

  vProc.stdout.on("data", (chunk) => {
    vBuf = Buffer.concat([vBuf, chunk]);
    while (vBuf.length >= FRAME_BYTES) {
      latestFrame = vBuf.subarray(0, FRAME_BYTES);
      vBuf = vBuf.subarray(FRAME_BYTES);
    }
    if (latestFrame && !encoding && viewers.size > 0) {
      processLatestFrame();
    }
  });

  async function processLatestFrame() {
    encoding = true;
    try {
      while (latestFrame && viewers.size > 0) {
        const frame = latestFrame;
        latestFrame = null;

        const sendAll = forceFullKeyframe || prevFrame === null;
        forceFullKeyframe = false;

        const dirtyTiles = [];
        for (let ty = 0; ty < ROWS; ty++) {
          for (let tx = 0; tx < COLS; tx++) {
            if (sendAll || tileChanged(frame, prevFrame, tx, ty)) {
              dirtyTiles.push({ tx, ty });
            }
          }
        }

        prevFrame = Buffer.from(frame);
        if (dirtyTiles.length === 0) continue;

        // Encode only dirty 80x80 tiles in parallel with native libjpeg-turbo (sharp)
        const encoded = await Promise.all(
          dirtyTiles.map(async ({ tx, ty }) => {
            const tileBuf = extractTileRgb(frame, tx, ty);
            const jpg = await sharp(tileBuf, { raw: { width: TILE_SIZE, height: TILE_SIZE, channels: 3 } })
              .jpeg({ quality: 78 })
              .toBuffer();
            return { tx, ty, jpg };
          })
        );

        // Pack 0x03 batch: [0x03][count:u16][tx:u8, ty:u8, len:u32, jpgBytes]...
        let totalLen = 3;
        for (const t of encoded) totalLen += 6 + t.jpg.length;

        const packet = Buffer.allocUnsafe(totalLen);
        packet[0] = 0x03;
        packet.writeUInt16BE(encoded.length, 1);
        let offset = 3;
        for (const t of encoded) {
          packet[offset] = t.tx;
          packet[offset + 1] = t.ty;
          packet.writeUInt32BE(t.jpg.length, offset + 2);
          t.jpg.copy(packet, offset + 6);
          offset += 6 + t.jpg.length;
        }
        broadcastRaw(packet);
      }
    } catch (err) {
      console.error("[SyncScreen] Tile encode error:", err.message);
    } finally {
      encoding = false;
    }
  }

  function tileChanged(curr, prev, tx, ty) {
    const startX = tx * TILE_SIZE;
    const startY = ty * TILE_SIZE;
    const rowBytes = TILE_SIZE * 3;
    const stride = WIDTH * 3;
    // Sample every 2nd row for ultra-fast diffing
    for (let y = 0; y < TILE_SIZE; y += 2) {
      const off = (startY + y) * stride + startX * 3;
      if (curr.compare(prev, off, off + rowBytes, off, off + rowBytes) !== 0) {
        return true;
      }
    }
    return false;
  }

  function extractTileRgb(frame, tx, ty) {
    const out = Buffer.allocUnsafe(TILE_SIZE * TILE_SIZE * 3);
    const startX = tx * TILE_SIZE;
    const startY = ty * TILE_SIZE;
    const rowBytes = TILE_SIZE * 3;
    const stride = WIDTH * 3;
    for (let y = 0; y < TILE_SIZE; y++) {
      const srcOff = (startY + y) * stride + startX * 3;
      frame.copy(out, y * rowBytes, srcOff, srcOff + rowBytes);
    }
    return out;
  }

  // 2. FFmpeg 48kHz Stereo PCM Audio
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
  const AUDIO_CHUNK_BYTES = 3840;

  aProc.stdout.on("data", (chunk) => {
    aBuf = Buffer.concat([aBuf, chunk]);
    while (aBuf.length >= AUDIO_CHUNK_BYTES) {
      const slice = aBuf.subarray(0, AUDIO_CHUNK_BYTES);
      aBuf = aBuf.subarray(AUDIO_CHUNK_BYTES);
      if (viewers.size > 0) {
        const packet = Buffer.allocUnsafe(1 + slice.length);
        packet[0] = 0x02;
        slice.copy(packet, 1);
        broadcastRaw(packet);
      }
    }
  });
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
