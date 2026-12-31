package com.arnav.syncscreen;

import net.minecraft.client.Minecraft;

public class ClientOpener {
    public static void openBrowser() {
        Minecraft.getInstance().setScreen(new BrowserControlScreen());
    }
}
