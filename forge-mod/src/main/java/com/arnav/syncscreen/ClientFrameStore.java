package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ClientFrameStore {
    private static final int SCREEN_W = 1280;
    private static final int SCREEN_H = 720;
    private static final int TILE_SIZE = 80;

    private static DynamicTexture texture;
    private static ResourceLocation textureId;

    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SyncScreen-Tile-Decoder");
        t.setDaemon(true);
        return t;
    });

    private record DecodedTile(int tx, int ty, int w, int h, int[] abgr) {}

    public static void updateDirtyTiles(byte[] batchPayload) {
        DECODER.execute(() -> {
            try {
                ByteBuffer buf = ByteBuffer.wrap(batchPayload).order(ByteOrder.BIG_ENDIAN);
                if (buf.remaining() < 2) return;
                int count = buf.getShort() & 0xFFFF;
                List<DecodedTile> tiles = new ArrayList<>(count);

                for (int i = 0; i < count; i++) {
                    if (buf.remaining() < 6) break;
                    int tx = buf.get() & 0xFF;
                    int ty = buf.get() & 0xFF;
                    int len = buf.getInt();
                    if (len <= 0 || buf.remaining() < len) break;
                    byte[] jpg = new byte[len];
                    buf.get(jpg);

                    BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpg));
                    if (img == null) continue;
                    int w = img.getWidth();
                    int h = img.getHeight();
                    int[] abgr = toAbgr(img, w, h);
                    tiles.add(new DecodedTile(tx, ty, w, h, abgr));
                }

                if (tiles.isEmpty()) return;

                Minecraft.getInstance().execute(() -> {
                    ensureTexture();
                    NativeImage nativeImg = texture.getPixels();
                    if (nativeImg == null) return;

                    for (DecodedTile t : tiles) {
                        int baseX = t.tx * TILE_SIZE;
                        int baseY = t.ty * TILE_SIZE;
                        for (int y = 0; y < t.h; y++) {
                            int py = baseY + y;
                            if (py >= SCREEN_H) break;
                            int row = y * t.w;
                            for (int x = 0; x < t.w; x++) {
                                int px = baseX + x;
                                if (px >= SCREEN_W) break;
                                nativeImg.setPixelRGBA(px, py, t.abgr[row + x]);
                            }
                        }
                    }
                    texture.upload();
                });
            } catch (Exception ignored) {}
        });
    }

    private static int[] toAbgr(BufferedImage img, int w, int h) {
        int[] abgr = new int[w * h];
        if (img.getType() == BufferedImage.TYPE_3BYTE_BGR) {
            byte[] bgr = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
            for (int i = 0, p = 0; i < bgr.length && p < abgr.length; i += 3, p++) {
                int b = bgr[i] & 0xFF;
                int g = bgr[i + 1] & 0xFF;
                int r = bgr[i + 2] & 0xFF;
                abgr[p] = 0xFF000000 | (b << 16) | (g << 8) | r;
            }
        } else {
            int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
            for (int i = 0; i < argb.length; i++) {
                int c = argb[i];
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                abgr[i] = 0xFF000000 | (b << 16) | (g << 8) | r;
            }
        }
        return abgr;
    }

    private static void ensureTexture() {
        if (texture == null) {
            texture = new DynamicTexture(new NativeImage(SCREEN_W, SCREEN_H, false));
            textureId = Minecraft.getInstance().getTextureManager().register("syncscreen_live", texture);
        }
    }

    public static ResourceLocation getTextureId() {
        return textureId;
    }
}
