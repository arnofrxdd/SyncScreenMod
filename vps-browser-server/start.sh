#!/bin/bash
set -e

# Start virtual X display
Xvfb :99 -screen 0 1280x720x24 -ac &
export DISPLAY=:99
sleep 1

# Find Playwright's installed Chromium binary and launch it as a normal browser (no automation flags)
CHROME_BIN=$(find /ms-playwright -name "chrome" -type f | head -n 1)
"$CHROME_BIN" \
  --no-sandbox \
  --disable-dev-shm-usage \
  --remote-debugging-port=9222 \
  --user-data-dir=/data/chrome-profile \
  --window-size=1280,720 \
  --no-first-run \
  --no-default-browser-check \
  "https://www.youtube.com" &

# Wait for CDP port 9222
for i in $(seq 1 30); do
  if curl -s http://127.0.0.1:9222/json/version >/dev/null 2>&1; then
    break
  fi
  sleep 0.5
done

exec node server.js
