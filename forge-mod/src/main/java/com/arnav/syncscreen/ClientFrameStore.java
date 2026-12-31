package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.jcodec.codecs.h264.H264Decoder;
import org.jcodec.common.model.ColorSpace;
import org.jcodec.common.model.Picture;

import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class ClientFrameStore {
    private static final int SCREEN_W = 1280;
    private static final int SCREEN_H = 720;

    private static DynamicTexture texture;
    private static ResourceLocation textureId;
    private static int texWidth = 0;
    private static int texHeight = 0;

    private static final BlockingQueue<byte[]> frameQueue = new LinkedBlockingQueue<>(4);
    private static final H264Decoder decoder = new H264Decoder();
    private static Picture yuvScratch = Picture.create(SCREEN_W, SCREEN_H, ColorSpace.YUV420);
    private static volatile boolean threadStarted = false;

    public static void updateH264Frame(byte[] annexBFrame) {
        if (!threadStarted) {
            threadStarted = true;
            Thread t = new Thread(ClientFrameStore::decodeLoop, "SyncScreen-H264-Decoder");
            t.setDaemon(true);
            t.start();
        }
        // Keep queue small; drop oldest non-keyframe if lagging
        if (frameQueue.remainingCapacity() == 0) {
            frameQueue.poll();
        }
        frameQueue.offer(annexBFrame);
    }

    private static void decodeLoop() {
        while (true) {
            try {
                byte[] au = frameQueue.take();
                Picture pic = decoder.decodeFrame(ByteBuffer.wrap(au), yuvScratch.getData());
                if (pic == null) continue;

                int w = pic.getCroppedWidth();
                int h = pic.getCroppedHeight();
                if (w <= 0 || h <= 0) continue;

                byte[] yPlane = pic.getPlaneData(0);
                byte[] uPlane = pic.getPlaneData(1);
                byte[] vPlane = pic.getPlaneData(2);
                int yStride = pic.getWidth();
                int uvStride = pic.getPlaneWidth(1);

                int[] abgr = new int[w * h];
                for (int y = 0; y < h; y++) {
                    int yRow = y * yStride;
                    int uvRow = (y >> 1) * uvStride;
                    int outRow = y * w;
                    for (int x = 0; x < w; x++) {
                        int yVal = (yPlane[yRow + x] + 128) << 8;
                        int uVal = uPlane[uvRow + (x >> 1)];
                        int vVal = vPlane[uvRow + (x >> 1)];

                        int r = (yVal + 359 * vVal) >> 8;
                        int g = (yVal - 88 * uVal - 183 * vVal) >> 8;
                        int b = (yVal + 454 * uVal) >> 8;

                        r = r < 0 ? 0 : (r > 255 ? 255 : r);
                        g = g < 0 ? 0 : (g > 255 ? 255 : g);
                        b = b < 0 ? 0 : (b > 255 ? 255 : b);

                        abgr[outRow + x] = 0xFF000000 | (b << 16) | (g << 8) | r;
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
                                nativeImg.setPixelRGBA(x, y, abgr[row + x]);
                            }
                        }
                        texture.upload();
                    }
                });
            } catch (InterruptedException e) {
                break;
            } catch (Exception ignored) {}
        }
    }

    public static ResourceLocation getTextureId() {
        return textureId;
    }
}
