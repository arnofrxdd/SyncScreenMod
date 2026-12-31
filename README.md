# SyncScreenMod (VPS + Forge 1.20.1)

**Zero-desync** server-authoritative Chrome screen block for Minecraft `1.20.1` Forge.

## 1. On Your VPS (Server)
1. Start the single headless Chrome sidecar:
   ```bash
   cd vps-browser-server
   docker compose up -d
   ```
   *(Or without Docker: `npm install && npx playwright install chromium && npm start`)*
2. Put `syncscreen-1.0.0.jar` into your **VPS Minecraft Forge `1.20.1` server's `mods/` folder** and start the server.

## 2. On Each Player's PC/Mac (Client)
1. Install **Minecraft Forge `1.20.1`**.
2. Put the **same `syncscreen-1.0.0.jar`** into their `mods/` folder.
3. Join your VPS IP!

## 3. In-Game Controls
- Place the **Sync Screen Block** (Functional Blocks tab).
- **Right-click** the block to open the interactive browser GUI (enter URL, click, scroll, type, Back/Reload) — every player sees the exact same screen in sync.
- Or use `/screenurl https://youtube.com`.
