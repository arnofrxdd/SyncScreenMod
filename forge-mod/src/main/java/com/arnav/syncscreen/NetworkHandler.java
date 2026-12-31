package com.arnav.syncscreen;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

public class NetworkHandler {
    private static final String PROTOCOL = "2";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation(SyncScreenMod.MODID, "main"),
        () -> PROTOCOL,
        PROTOCOL::equals,
        PROTOCOL::equals
    );

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, BrowserInputPacket.class, BrowserInputPacket::encode, BrowserInputPacket::decode, BrowserInputPacket::handle);
    }

    public static void sendInputToServer(String jsonPayload) {
        CHANNEL.sendToServer(new BrowserInputPacket(jsonPayload));
    }

    public static class BrowserInputPacket {
        private final String json;

        public BrowserInputPacket(String json) {
            this.json = json;
        }

        public static void encode(BrowserInputPacket msg, FriendlyByteBuf buf) {
            buf.writeUtf(msg.json, 2048);
        }

        public static BrowserInputPacket decode(FriendlyByteBuf buf) {
            return new BrowserInputPacket(buf.readUtf(2048));
        }

        public static void handle(BrowserInputPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> ServerBrowserBridge.sendJson(msg.json));
            ctx.get().setPacketHandled(true);
        }
    }
}
