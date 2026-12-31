#!/bin/bash
set -e

# 1. Start virtual X display (1280x720)
Xvfb :99 -screen 0 1280x720x24 -ac &
export DISPLAY=:99
sleep 1

# 2. Start PulseAudio virtual sink for browser audio capture
pulseaudio --start --exit-idle-time=-1 --disallow-exit
pactl load-module module-null-sink sink_name=BrowserAudio sink_properties=device.description=BrowserAudio >/dev/null
export PULSE_SINK=BrowserAudio

# 3. Launch real Chromium in kiosk mode (no tab/URL bar so clicks align 1-to-1)
CHROME_BIN=$(find /ms-playwright -name "chrome" -type f | head -n 1)
"$CHROME_BIN" \
  --no-sandbox \
  --disable-dev-shm-usage \
  --remote-debugging-port=9222 \
  --user-data-dir=/data/chrome-profile \
  --window-size=1280,720 \
  --window-position=0,0 \
  --kiosk \
  --no-first-run \
  --no-default-browser-check \
  --autoplay-policy=no-user-gesture-required \
  "https://www.youtube.com" &

for i in $(seq 1 30); do
  if curl -s http://127.0.0.1:9222/json/version >/dev/null 2>&1; then
    break
  fi
  sleep 0.5
done

exec node server.js
