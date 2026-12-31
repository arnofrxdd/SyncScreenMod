package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

public class ClientFrameStore {
    private static DynamicTexture texture;
    private static ResourceLocation textureId;
    private static int texWidth = 0;
    private static int texHeight = 0;
    private static ByteBuffer reusableRgbaBuffer;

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
                int[] argbPixels = img.getRGB(0, 0, w, h, null, 0, w);

                int byteSize = w * h * 4;
                if (reusableRgbaBuffer == null || reusableRgbaBuffer.capacity() != byteSize) {
                    reusableRgbaBuffer = BufferUtils.createByteBuffer(byteSize);
                }
                reusableRgbaBuffer.clear();

                for (int i = 0; i < argbPixels.length; i++) {
                    int argb = argbPixels[i];
                    reusableRgbaBuffer.put((byte) ((argb >> 16) & 0xFF)); // R
                    reusableRgbaBuffer.put((byte) ((argb >> 8) & 0xFF));  // G
                    reusableRgbaBuffer.put((byte) (argb & 0xFF));         // B
                    reusableRgbaBuffer.put((byte) 0xFF);                  // A
                }
                reusableRgbaBuffer.flip();

                final ByteBuffer uploadBuf = reusableRgbaBuffer;
                Minecraft.getInstance().execute(() -> {
                    if (texture == null || texWidth != w || texHeight != h) {
                        if (texture != null) texture.close();
                        texture = new DynamicTexture(new NativeImage(w, h, false));
                        texWidth = w;
                        texHeight = h;
                        textureId = Minecraft.getInstance().getTextureManager().register("syncscreen_live", texture);
                    }
                    texture.bind();
                    GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, uploadBuf);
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
