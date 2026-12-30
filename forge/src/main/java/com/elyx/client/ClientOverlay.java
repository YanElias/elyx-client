package com.elyx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

/**
 * ELYX HUD and client GUI keybinds.
 * F8 toggles the HUD; Right Shift opens the HTML interface.
 */
public class ClientOverlay {
    private static final KeyBinding TOGGLE_HUD = new KeyBinding(
        "key.elyx.toggleHud",
        Keyboard.KEY_F8,
        "key.categories.elyx"
    );

    private static final KeyBinding OPEN_GUI = new KeyBinding(
        "key.elyx.openGui",
        Keyboard.KEY_RSHIFT,
        "key.categories.elyx"
    );

    private boolean hudEnabled = true;

    public ClientOverlay() {
        ClientRegistry.registerKeyBinding(TOGGLE_HUD);
        ClientRegistry.registerKeyBinding(OPEN_GUI);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft minecraft = Minecraft.getMinecraft();

        while (TOGGLE_HUD.isPressed()) {
            hudEnabled = !hudEnabled;
        }

        while (OPEN_GUI.isPressed()) {
            if (minecraft.currentScreen == null) {
                minecraft.displayGuiScreen(new ElyxBrowserScreen());
            }
        }
    }

    @SubscribeEvent
    public void onRenderGameOverlay(RenderGameOverlayEvent.Text event) {
        if (!hudEnabled || event.type != RenderGameOverlayEvent.ElementType.TEXT) {
            return;
        }

        Minecraft minecraft = Minecraft.getMinecraft();
        EntityPlayerSP player = minecraft.thePlayer;

        if (player == null || minecraft.fontRendererObj == null) {
            return;
        }

        int x = 7;
        int y = 7;

        minecraft.fontRendererObj.drawStringWithShadow(
            "ELYX CLIENT",
            x,
            y,
            0xE8C94B
        );

        minecraft.fontRendererObj.drawStringWithShadow(
            "FPS: " + Minecraft.getDebugFPS(),
            x,
            y + 12,
            0xFFFFFF
        );

        String coordinates = String.format(
            "XYZ: %.1f / %.1f / %.1f",
            player.posX,
            player.posY,
            player.posZ
        );

        minecraft.fontRendererObj.drawStringWithShadow(
            coordinates,
            x,
            y + 24,
            0xFFFFFF
        );
    }
}
