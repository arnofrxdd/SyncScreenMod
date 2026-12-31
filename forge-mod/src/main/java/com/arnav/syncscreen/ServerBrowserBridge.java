package com.arnav.syncscreen;

import net.minecraft.server.MinecraftServer;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class ServerBrowserBridge {
    private static volatile WebSocket ws;
    private static volatile MinecraftServer server;
    private static volatile boolean running = false;
    private static ScheduledExecutorService scheduler;

    public static void start(MinecraftServer mcServer) {
        server = mcServer;
        running = true;
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SyncScreen-Bridge");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(() -> {
            if (running && ws == null) {
                connect();
            }
        }, 0, 3, TimeUnit.SECONDS);
    }

    private static void connect() {
        String wsUrl = System.getProperty("syncscreen.ws", "ws://127.0.0.1:8765");
        try {
            HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

                    @Override
                    public void onOpen(WebSocket webSocket) {
                        ws = webSocket;
                        System.out.println("[SyncScreen] Connected to browser-server at " + wsUrl);
                        webSocket.request(1);
                    }

                    @Override
                    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                        byte[] bytes = new byte[data.remaining()];
                        data.get(bytes);
                        buffer.writeBytes(bytes);
                        if (last) {
                            byte[] frame = buffer.toByteArray();
                            buffer.reset();
                            if (server != null) {
                                server.execute(() -> NetworkHandler.broadcastFrame(frame));
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        System.out.println("[SyncScreen] Browser-server disconnected (" + reason + "), will retry...");
                        ws = null;
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        System.err.println("[SyncScreen] WebSocket error: " + error.getMessage());
                        ws = null;
                    }
                })
                .join();
        } catch (Exception e) {
            ws = null;
            System.err.println("[SyncScreen] Waiting for browser-server at " + wsUrl + "...");
        }
    }

    public static void sendJson(String json) {
        WebSocket socket = ws;
        if (socket != null) {
            socket.sendText(json, true);
        }
    }

    public static void stop() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "Server stopping");
            ws = null;
        }
        server = null;
    }
}
