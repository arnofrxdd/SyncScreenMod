package com.arnav.syncscreen;

import net.minecraft.server.MinecraftServer;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletionStage;

public class ServerBrowserBridge {
    private static WebSocket ws;
    private static MinecraftServer server;

    public static void start(MinecraftServer mcServer) {
        server = mcServer;
        String wsUrl = System.getProperty("syncscreen.ws", "ws://127.0.0.1:8765");
        HttpClient.newHttpClient().newWebSocketBuilder()
            .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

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
                    return WebSocket.Listener.super.onBinary(webSocket, data, last);
                }
            })
            .thenAccept(socket -> ws = socket)
            .exceptionally(ex -> {
                System.err.println("[SyncScreen] Browser server not reachable at " + wsUrl + ": " + ex.getMessage());
                return null;
            });
    }

    public static void sendJson(String json) {
        if (ws != null) {
            ws.sendText(json, true);
        }
    }

    public static void stop() {
        if (ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "Server stopping");
            ws = null;
        }
        server = null;
    }
}
