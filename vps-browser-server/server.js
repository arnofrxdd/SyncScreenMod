const { chromium } = require("playwright");
const { WebSocketServer } = require("ws");

const PORT = Number(process.env.PORT || 8765);
const WIDTH = 854;
const HEIGHT = 480;
const FPS = 18;

async function main() {
  const browser = await chromium.launch({
    headless: true,
    args: ["--no-sandbox", "--disable-dev-shm-usage"]
  });
  const context = await browser.newContext({ viewport: { width: WIDTH, height: HEIGHT } });
  const page = await context.newPage();
  await page.goto("https://www.google.com", { waitUntil: "domcontentloaded" });

  const wss = new WebSocketServer({ host: "127.0.0.1", port: PORT });
  console.log(`[SyncScreen] Headless Chrome listening on ws://127.0.0.1:${PORT}`);

  const clients = new Set();

  wss.on("connection", (ws) => {
    clients.add(ws);
    console.log(`[SyncScreen] Forge server connected (${clients.size})`);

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

  setInterval(async () => {
    if (clients.size === 0) return;
    try {
      const buf = await page.screenshot({ type: "jpeg", quality: 65 });
      for (const ws of clients) {
        if (ws.readyState === 1) ws.send(buf);
      }
    } catch (_) {}
  }, Math.round(1000 / FPS));
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
