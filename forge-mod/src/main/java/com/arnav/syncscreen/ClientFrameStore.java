package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

public class ClientFrameStore {
    private static DynamicTexture texture;
    private static ResourceLocation textureId;
    private static int texWidth = 0;
    private static int texHeight = 0;

    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SyncScreen-JPEG-Decoder");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicReference<byte[]> pendingJpeg = new AtomicReference<>(null);
    private static volatile boolean decoding = false;

    public static void updateFrame(byte[] jpegBytes) {
        pendingJpeg.set(jpegBytes);
        if (!decoding) {
            decoding = true;
            DECODER.execute(ClientFrameStore::decodeLoop);
        }
    }

    private static void decodeLoop() {
        try {
            while (true) {
                byte[] jpeg = pendingJpeg.getAndSet(null);
                if (jpeg == null) break;

                BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
                if (img == null) continue;

                int w = img.getWidth();
                int h = img.getHeight();
                int[] abgrPixels = new int[w * h];

                if (img.getType() == BufferedImage.TYPE_3BYTE_BGR) {
                    byte[] bgr = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
                    for (int i = 0, p = 0; i < bgr.length && p < abgrPixels.length; i += 3, p++) {
                        int b = bgr[i] & 0xFF;
                        int g = bgr[i + 1] & 0xFF;
                        int r = bgr[i + 2] & 0xFF;
                        abgrPixels[p] = 0xFF000000 | (b << 16) | (g << 8) | r;
                    }
                } else {
                    int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
                    for (int i = 0; i < argb.length; i++) {
                        int c = argb[i];
                        int r = (c >> 16) & 0xFF;
                        int g = (c >> 8) & 0xFF;
                        int b = c & 0xFF;
                        abgrPixels[i] = 0xFF000000 | (b << 16) | (g << 8) | r;
                    }
                }

                Minecraft.getInstance().execute(() -> {
                    if (texture == null || texWidth != w || texHeight != h) {
                        if (texture != null) texture.close();
                        texture = new DynamicTexture(new NativeImage(w, h, false));
                        texWidth = w;
                        texHeight = h;
                        textureId = Minecraft.getInstance().getTextureManager().register("syncscreen_live", texture);
                    }
                    NativeImage nativeImg = texture.getPixels();
                    if (nativeImg != null) {
                        for (int y = 0; y < h; y++) {
                            int row = y * w;
                            for (int x = 0; x < w; x++) {
                                nativeImg.setPixelRGBA(x, y, abgrPixels[row + x]);
                            }
                        }
                        texture.upload();
                    }
                });
            }
        } catch (Exception ignored) {
        } finally {
            decoding = false;
            if (pendingJpeg.get() != null) {
                updateFrame(pendingJpeg.getAndSet(null));
            }
        }
    }

    public static ResourceLocation getTextureId() {
        return textureId;
    }
}
