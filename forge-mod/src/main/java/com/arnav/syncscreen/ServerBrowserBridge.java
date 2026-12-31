package com.arnav.syncscreen;

import net.minecraft.server.MinecraftServer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class ServerBrowserBridge {
    private static volatile WebSocket ws;
    private static volatile boolean running = false;
    private static ScheduledExecutorService scheduler;

    public static void start(MinecraftServer mcServer) {
        running = true;
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SyncScreen-ControlBridge");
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
                    @Override
                    public void onOpen(WebSocket webSocket) {
                        ws = webSocket;
                        System.out.println("[SyncScreen] Connected to control WS at " + wsUrl);
                        webSocket.request(1);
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
    }
}
