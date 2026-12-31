package com.arnav.syncscreen;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

public class ScreenBlockRenderer implements BlockEntityRenderer<ScreenBlockEntity> {
    public ScreenBlockRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(ScreenBlockEntity be, float partialTick, PoseStack poseStack, MultiBufferSource buffer, int packedLight, int packedOverlay) {
        ResourceLocation tex = ClientFrameStore.getTextureId();
        if (tex == null) return;

        poseStack.pushPose();
        Matrix4f mat = poseStack.last().pose();
        VertexConsumer vc = buffer.getBuffer(RenderType.entitySolid(tex));

        // 3x2 cinema screen centered above the Screen Block
        float x0 = -1.0f, x1 = 2.0f;
        float y0 = 1.1f, y1 = 3.1f;
        float z = 0.52f;

        vc.vertex(mat, x0, y0, z).color(255, 255, 255, 255).uv(0, 1).overlayCoords(packedOverlay).uv2(15728880).normal(0, 0, 1).endVertex();
        vc.vertex(mat, x1, y0, z).color(255, 255, 255, 255).uv(1, 1).overlayCoords(packedOverlay).uv2(15728880).normal(0, 0, 1).endVertex();
        vc.vertex(mat, x1, y1, z).color(255, 255, 255, 255).uv(1, 0).overlayCoords(packedOverlay).uv2(15728880).normal(0, 0, 1).endVertex();
        vc.vertex(mat, x0, y1, z).color(255, 255, 255, 255).uv(0, 0).overlayCoords(packedOverlay).uv2(15728880).normal(0, 0, 1).endVertex();

        poseStack.popPose();
    }
}
