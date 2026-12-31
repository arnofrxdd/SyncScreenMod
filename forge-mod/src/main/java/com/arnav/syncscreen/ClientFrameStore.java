package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

public class ClientFrameStore {
    private static DynamicTexture texture;
    private static ResourceLocation textureId;

    public static void updateFrame(byte[] jpegBytes) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpegBytes));
            if (img == null) return;
            int w = img.getWidth();
            int h = img.getHeight();
            NativeImage nativeImg = new NativeImage(w, h, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = img.getRGB(x, y);
                    int a = (argb >> 24) & 0xFF;
                    int r = (argb >> 16) & 0xFF;
                    int g = (argb >> 8) & 0xFF;
                    int b = argb & 0xFF;
                    nativeImg.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
            if (texture == null) {
                texture = new DynamicTexture(nativeImg);
                textureId = Minecraft.getInstance().getTextureManager().register("syncscreen_live", texture);
            } else {
                texture.setPixels(nativeImg);
                texture.upload();
            }
        } catch (Exception ignored) {}
    }

    public static ResourceLocation getTextureId() {
        return textureId;
    }
}

