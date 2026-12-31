package com.arnav.syncscreen;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

public class BrowserControlScreen extends Screen {
    private EditBox urlBox;
    private int viewX, viewY, viewW, viewH;

    public BrowserControlScreen() {
        super(Component.literal("SyncScreen Browser"));
    }

    @Override
    protected void init() {
        int maxW = this.width - 32;
        int maxH = this.height - 56;
        if (maxW * 9 <= maxH * 16) {
            viewW = maxW;
            viewH = (int) (viewW * (9.0 / 16.0));
        } else {
            viewH = maxH;
            viewW = (int) (viewH * (16.0 / 9.0));
        }
        viewX = (this.width - viewW) / 2;
        viewY = 40;

        addRenderableWidget(Button.builder(Component.literal("<"), b ->
            NetworkHandler.sendInputToServer("{\"type\":\"back\"}")
        ).bounds(viewX, 12, 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("R"), b ->
            NetworkHandler.sendInputToServer("{\"type\":\"reload\"}")
        ).bounds(viewX + 28, 12, 24, 20).build());

        urlBox = new EditBox(this.font, viewX + 56, 12, viewW - 110, 20, Component.literal("URL"));
        urlBox.setMaxLength(512);
        urlBox.setValue("https://www.google.com");
        addRenderableWidget(urlBox);

        addRenderableWidget(Button.builder(Component.literal("Go"), b -> navigate()).bounds(viewX + viewW - 50, 12, 50, 20).build());
    }

    private void navigate() {
        String url = urlBox.getValue().trim().replace("\"", "\\\"");
        if (!url.isEmpty()) {
            NetworkHandler.sendInputToServer("{\"type\":\"navigate\",\"url\":\"" + url + "\"}");
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(viewX - 2, viewY - 2, viewX + viewW + 2, viewY + viewH + 2, 0xFF222222);

        ResourceLocation tex = ClientFrameStore.getTextureId();
        if (tex != null) {
            RenderSystem.setShaderTexture(0, tex);
            g.blit(tex, viewX, viewY, 0, 0, viewW, viewH, viewW, viewH);
        } else {
            g.drawCenteredString(this.font, "Waiting for VPS browser frames...", this.width / 2, viewY + viewH / 2, 0xAAAAAA);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX >= viewX && mouseX <= viewX + viewW && mouseY >= viewY && mouseY <= viewY + viewH) {
            double nx = (mouseX - viewX) / viewW;
            double ny = (mouseY - viewY) / viewH;
            NetworkHandler.sendInputToServer(String.format(java.util.Locale.US, "{\"type\":\"click\",\"nx\":%.4f,\"ny\":%.4f}", nx, ny));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= viewX && mouseX <= viewX + viewW && mouseY >= viewY && mouseY <= viewY + viewH) {
            int dy = (int) (-delta * 120);
            NetworkHandler.sendInputToServer("{\"type\":\"scroll\",\"dy\":" + dy + "}");
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (urlBox.isFocused() && (keyCode == 257 || keyCode == 335)) {
            navigate();
            return true;
        }
        if (!urlBox.isFocused()) {
            if (keyCode == 257 || keyCode == 335) {
                NetworkHandler.sendInputToServer("{\"type\":\"key\",\"key\":\"Enter\"}");
                return true;
            }
            if (keyCode == 259) {
                NetworkHandler.sendInputToServer("{\"type\":\"key\",\"key\":\"Backspace\"}");
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (!urlBox.isFocused()) {
            String escaped = String.valueOf(codePoint).replace("\\", "\\\\").replace("\"", "\\\"");
            NetworkHandler.sendInputToServer("{\"type\":\"type\",\"text\":\"" + escaped + "\"}");
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
