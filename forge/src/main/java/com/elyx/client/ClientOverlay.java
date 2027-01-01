package com.elyx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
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
    private GuiScreen lastScreen;
    private GuiMainMenu suppressedMainMenu;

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
        GuiScreen currentScreen = minecraft.currentScreen;

        // Give the in-world ClickGUI shortcut priority over Main Menu
        // replacement logic. This prevents a screen transition from consuming
        // the tick before Right Shift is handled.
        while (OPEN_GUI.isPressed()) {
            if (minecraft.theWorld != null && currentScreen == null) {
                System.out.println("[ELYX] Right Shift -> clickgui.html (in-game)");
                minecraft.displayGuiScreen(new ElyxBrowserScreen(false));
                lastScreen = minecraft.currentScreen;
                return;
            }
        }

        if (currentScreen instanceof GuiMainMenu) {
            if (currentScreen == suppressedMainMenu) {
                lastScreen = currentScreen;
                return;
            }
            // Closing the custom Main Menu intentionally returns to the vanilla
            // Main Menu for this transition; do not immediately replace it again.
            if (lastScreen instanceof ElyxBrowserScreen
                    && ((ElyxBrowserScreen) lastScreen).isMainMenu()) {
                suppressedMainMenu = (GuiMainMenu) currentScreen;
                lastScreen = currentScreen;
                return;
            }
            minecraft.displayGuiScreen(new ElyxBrowserScreen(true));
            lastScreen = minecraft.currentScreen;
            return;
        }
        if (suppressedMainMenu != null && currentScreen != suppressedMainMenu) {
            suppressedMainMenu = null;
        }
        lastScreen = currentScreen;

        while (TOGGLE_HUD.isPressed()) {
            hudEnabled = !hudEnabled;
            ElyxModuleManager.get().setOverlaysVisible(hudEnabled);
        }

        while (OPEN_HUD_EDITOR.isPressed()) {
            if (minecraft.currentScreen == null && minecraft.theWorld != null) {
                minecraft.displayGuiScreen(new ElyxHudEditorScreen());
            }
        }
    }

}
