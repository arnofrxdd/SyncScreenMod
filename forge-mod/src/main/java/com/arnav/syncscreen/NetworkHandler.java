package com.arnav.syncscreen;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

public class NetworkHandler {
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation(SyncScreenMod.MODID, "main"),
        () -> PROTOCOL,
        PROTOCOL::equals,
        PROTOCOL::equals
    );

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, FramePacket.class, FramePacket::encode, FramePacket::decode, FramePacket::handle);
        CHANNEL.registerMessage(id++, BrowserInputPacket.class, BrowserInputPacket::encode, BrowserInputPacket::decode, BrowserInputPacket::handle);
    }

    public static void broadcastFrame(byte[] jpegBytes) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new FramePacket(jpegBytes));
    }

    public static void sendInputToServer(String jsonPayload) {
        CHANNEL.sendToServer(new BrowserInputPacket(jsonPayload));
    }

    public static class FramePacket {
        private final byte[] jpeg;

        public FramePacket(byte[] jpeg) {
            this.jpeg = jpeg;
        }

        public static void encode(FramePacket msg, FriendlyByteBuf buf) {
            buf.writeByteArray(msg.jpeg);
        }

        public static FramePacket decode(FriendlyByteBuf buf) {
            return new FramePacket(buf.readByteArray(1_048_576));
        }

        public static void handle(FramePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientFrameStore.updateFrame(msg.jpeg))
            );
            ctx.get().setPacketHandled(true);
        }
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
