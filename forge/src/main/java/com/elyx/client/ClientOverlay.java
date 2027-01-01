package com.elyx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import org.lwjgl.input.Keyboard;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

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

    private static final KeyBinding OPEN_HUD_EDITOR = new KeyBinding(
        "key.elyx.hudEditor",
        Keyboard.KEY_F7,
        "key.categories.elyx"
    );

    private boolean hudEnabled = true;

    public ClientOverlay() {
        ClientRegistry.registerKeyBinding(TOGGLE_HUD);
        ClientRegistry.registerKeyBinding(OPEN_GUI);
        ClientRegistry.registerKeyBinding(OPEN_HUD_EDITOR);
        ElyxModuleManager.get().registerKeyBindings();
        ElyxModuleManager.get().setOverlaysVisible(hudEnabled);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft minecraft = Minecraft.getMinecraft();

        while (TOGGLE_HUD.isPressed()) {
            hudEnabled = !hudEnabled;
            ElyxModuleManager.get().setOverlaysVisible(hudEnabled);
        }

        while (OPEN_GUI.isPressed()) {
            if (minecraft.currentScreen == null) {
                minecraft.displayGuiScreen(new ElyxBrowserScreen());
            }
        }

        while (OPEN_HUD_EDITOR.isPressed()) {
            if (minecraft.currentScreen == null) {
                minecraft.displayGuiScreen(new ElyxHudEditorScreen());
            }
        }
    }

}
