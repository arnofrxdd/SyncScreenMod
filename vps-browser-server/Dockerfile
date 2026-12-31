FROM mcr.microsoft.com/playwright:v1.49.0-jammy
RUN apt-get update && apt-get install -y xvfb pulseaudio ffmpeg && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY server.js start.sh ./
RUN chmod +x start.sh && mkdir -p /data/chrome-profile
EXPOSE 8765 8766
CMD ["./start.sh"]
