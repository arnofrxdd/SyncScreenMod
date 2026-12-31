const { chromium } = require("playwright");
const { WebSocketServer } = require("ws");

const PORT = Number(process.env.PORT || 8765);
const WIDTH = 1280;
const HEIGHT = 720;

async function main() {
  const browser = await chromium.launch({
    headless: true,
    args: ["--no-sandbox", "--disable-dev-shm-usage"]
  });
  const context = await browser.newContext({
    viewport: { width: WIDTH, height: HEIGHT },
    deviceScaleFactor: 1
  });
  const page = await context.newPage();
  const cdp = await context.newCDPSession(page);

  await page.goto("https://www.google.com", { waitUntil: "domcontentloaded" });

  const wss = new WebSocketServer({ host: "127.0.0.1", port: PORT });
  console.log(`[SyncScreen] 720p CDP Screencast listening on ws://127.0.0.1:${PORT}`);

  const clients = new Set();

  // Hardware-composited CDP Screencast pushes frames only when pixels change (much faster & higher quality than screenshot)
  await cdp.send("Page.startScreencast", {
    format: "jpeg",
    quality: 80,
    maxWidth: WIDTH,
    maxHeight: HEIGHT,
    everyNthFrame: 1
  });

  cdp.on("Page.screencastFrame", async (event) => {
    try {
      await cdp.send("Page.screencastFrameAck", { sessionId: event.sessionId });
    } catch (_) {}

    if (clients.size === 0) return;
    const buf = Buffer.from(event.data, "base64");
    for (const ws of clients) {
      if (ws.readyState === 1 && ws.bufferedAmount < 512 * 1024) {
        ws.send(buf);
      }
    }
  });

  wss.on("connection", (ws) => {
    clients.add(ws);
    console.log(`[SyncScreen] Forge server connected (${clients.size})`);

    // Send an immediate frame on connect so client doesn't wait for page movement
    page.screenshot({ type: "jpeg", quality: 80 }).then((buf) => {
      if (ws.readyState === 1) ws.send(buf);
    }).catch(() => {});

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

    ws.on("close", () => clients.delete(ws));
  });
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
