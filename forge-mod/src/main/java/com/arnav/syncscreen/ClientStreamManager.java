package com.arnav.syncscreen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class ClientStreamManager {
    private static volatile WebSocket ws;
    private static volatile boolean active = false;
    private static ScheduledExecutorService scheduler;

    public static void startForCurrentServer() {
        stop();
        active = true;
        String host = resolveServerHost();
        String streamUrl = "ws://" + host + ":8766";

        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SyncScreen-StreamClient");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(() -> {
            if (active && ws == null) {
                connect(streamUrl);
            }
        }, 0, 3, TimeUnit.SECONDS);
    }

    private static String resolveServerHost() {
        ServerData data = Minecraft.getInstance().getCurrentServer();
        if (data != null && data.ip != null && !data.ip.isEmpty()) {
            String ip = data.ip;
            int colon = ip.lastIndexOf(':');
            if (colon > 0 && !ip.endsWith("]")) {
                return ip.substring(0, colon);
            }
            return ip;
        }
        return "127.0.0.1";
    }

    private static void connect(String streamUrl) {
        try {
            HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(streamUrl), new WebSocket.Listener() {
                    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

                    @Override
                    public void onOpen(WebSocket webSocket) {
                        ws = webSocket;
                        System.out.println("[SyncScreen] Connected to 60fps A/V stream at " + streamUrl);
                        webSocket.request(1);
                    }

                    @Override
                    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                        byte[] bytes = new byte[data.remaining()];
                        data.get(bytes);
                        buffer.writeBytes(bytes);
                        if (last) {
                            byte[] packet = buffer.toByteArray();
                            buffer.reset();
                            if (packet.length > 1) {
                                byte type = packet[0];
                                byte[] payload = new byte[packet.length - 1];
                                System.arraycopy(packet, 1, payload, 0, payload.length);
                                if (type == 0x04) {
                                    ClientFrameStore.updateH264Frame(payload);
                                } else if (type == 0x05) {
                                    ClientAudioPlayer.enqueueOpus(payload);
                                } else if (type == 0x02) {
                                    ClientAudioPlayer.enqueuePcm(payload);
                                }
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        ws = null;
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        ws = null;
                    }
                })
                .join();
        } catch (Exception e) {
            ws = null;
        }
    }

    public static void stop() {
        active = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (ws != null) {
            try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "Leaving server"); } catch (Exception ignored) {}
            ws = null;
        }
        ClientAudioPlayer.shutdown();
    }
}
