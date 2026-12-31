package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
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
        // Drop intermediate queued frames if decoder is busy so latency stays near-zero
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
                int[] argbPixels = img.getRGB(0, 0, w, h, null, 0, w);

                NativeImage nativeImg = new NativeImage(w, h, false);
                for (int y = 0; y < h; y++) {
                    int row = y * w;
                    for (int x = 0; x < w; x++) {
                        int argb = argbPixels[row + x];
                        int a = (argb >> 24) & 0xFF;
                        int r = (argb >> 16) & 0xFF;
                        int g = (argb >> 8) & 0xFF;
                        int b = argb & 0xFF;
                        nativeImg.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                    }
                }

                Minecraft.getInstance().execute(() -> {
                    if (texture == null || texWidth != w || texHeight != h) {
                        if (texture != null) texture.close();
                        texture = new DynamicTexture(nativeImg);
                        texWidth = w;
                        texHeight = h;
                        textureId = Minecraft.getInstance().getTextureManager().register("syncscreen_live", texture);
                    } else {
                        texture.setPixels(nativeImg);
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
