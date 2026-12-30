package com.elyx.client;

import java.io.IOException;
import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.fml.common.Loader;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/**
 * HTML-based ELYX interface rendered by the optional MCEF 1.8.9 mod.
 * Reflection keeps MCEF optional: ELYX still starts if the browser mod is absent.
 */
public class ElyxBrowserScreen extends GuiScreen {
    private static final String PAGE_URL = "mod://elyx/index.html?ingame=1";

    private Object browser;
    private Class<?> browserApi;
    private String status = "Preparing ELYX interface...";
    private boolean failed;
    private int lastWidth = -1;
    private int lastHeight = -1;

    @Override
    public void initGui() {
        super.initGui();

        if (!Loader.isModLoaded("mcef")) {
            fail("MCEF is not installed.",
                "Put the MCEF 1.8.9 JAR in forge/libs/mcef-1.8.9.jar, then run ./gradlew runClient.");
            return;
        }

        try {
            Class<?> provider = Class.forName("net.montoyo.mcef.api.MCEFApi");
            Class<?> apiType = Class.forName("net.montoyo.mcef.api.API");
            browserApi = Class.forName("net.montoyo.mcef.api.IBrowser");

            Object api = provider.getMethod("getAPI").invoke(null);
            if (api == null) {
                fail("MCEF could not initialize.", "The MCEF API returned no browser instance.");
                return;
            }

            boolean virtual = (Boolean) apiType.getMethod("isVirtual").invoke(api);
            if (virtual) {
                fail("MCEF is running in virtual mode.", "Check the MCEF log and its native files.");
                return;
            }

            browser = apiType.getMethod("createBrowser", String.class, boolean.class)
                .invoke(api, PAGE_URL, true);

            if (browser == null) {
                fail("The browser could not be created.", "MCEF returned an empty browser.");
                return;
            }

            browserApi.getMethod("resize", int.class, int.class).invoke(browser, width, height);
            lastWidth = width;
            lastHeight = height;
            status = "Loading ELYX interface...";
        } catch (Throwable error) {
            fail("Could not start the in-game browser.", error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : ": " + error.getMessage()));
        }
    }

    private void fail(String title, String detail) {
        failed = true;
        status = title + " " + detail;
    }

    private Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Method method = browserApi.getMethod(name, types);
        return method.invoke(browser, args);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        if (browser != null && !failed) {
            try {
                call("draw",
                    new Class<?>[] { double.class, double.class, double.class, double.class },
                    0.0D, 0.0D, (double) width, (double) height);

                boolean loading = (Boolean) call("isPageLoading", new Class<?>[0]);
                if (loading) {
                    drawCenteredString(fontRendererObj, "Loading ELYX Client...", width / 2, height - 24, 0xE8C94B);
                }
                super.drawScreen(mouseX, mouseY, partialTicks);
                return;
            } catch (Throwable error) {
                fail("The HTML page could not be rendered.", error.getClass().getSimpleName());
                closeBrowser();
            }
        }

        drawDefaultBackground();
        drawCenteredString(fontRendererObj, "ELYX CLIENT", width / 2, height / 2 - 42, 0xE8C94B);
        drawCenteredString(fontRendererObj, status, width / 2, height / 2 - 20, 0xFFFFFF);
        drawCenteredString(fontRendererObj, "Press ESC to close", width / 2, height / 2 + 18, 0x999999);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        if (browser != null && !failed && (width != lastWidth || height != lastHeight)) {
            try {
                call("resize", new Class<?>[] { int.class, int.class }, width, height);
                lastWidth = width;
                lastHeight = height;
            } catch (Throwable ignored) {
                // A resize failure is reported by the next render call.
            }
        }
    }

    @Override
    protected void handleMouseInput() throws IOException {
        if (browser == null || failed) {
            return;
        }

        while (Mouse.next()) {
            int x = Mouse.getEventX() * width / Math.max(1, mc.displayWidth);
            int y = height - Mouse.getEventY() * height / Math.max(1, mc.displayHeight) - 1;
            int modifiers = keyboardModifiers();
            int wheel = Mouse.getEventDWheel();
            int button = Mouse.getEventButton();

            try {
                if (wheel != 0) {
                    call("injectMouseWheel",
                        new Class<?>[] { int.class, int.class, int.class, int.class, int.class },
                        x, y, modifiers, 1, wheel);
                } else if (button == -1) {
                    call("injectMouseMove",
                        new Class<?>[] { int.class, int.class, int.class, boolean.class },
                        x, y, modifiers, false);
                } else {
                    int browserButton = button == 0 ? 1 : (button == 1 ? 3 : (button == 2 ? 2 : 0));
                    if (browserButton != 0) {
                        call("injectMouseButton",
                            new Class<?>[] { int.class, int.class, int.class, int.class, boolean.class, int.class },
                            x, y, modifiers, browserButton, Mouse.getEventButtonState(), 1);
                    }
                }
            } catch (Throwable error) {
                fail("Mouse input could not reach the browser.", error.getClass().getSimpleName());
            }
        }
    }

    @Override
    protected void handleKeyboardInput() throws IOException {
        if (browser == null || failed) {
            super.handleKeyboardInput();
            return;
        }

        while (Keyboard.next()) {
            int key = Keyboard.getEventKey();
            char character = Keyboard.getEventCharacter();
            boolean pressed = Keyboard.getEventKeyState();

            if (pressed && key == Keyboard.KEY_ESCAPE) {
                mc.displayGuiScreen(null);
                return;
            }

            try {
                if (pressed) {
                    call("injectKeyPressedByKeyCode",
                        new Class<?>[] { int.class, char.class, int.class },
                        key, character, keyboardModifiers());
                    if (character != 0) {
                        call("injectKeyTyped",
                            new Class<?>[] { char.class, int.class },
                            character, keyboardModifiers());
                    }
                } else {
                    call("injectKeyReleasedByKeyCode",
                        new Class<?>[] { int.class, char.class, int.class },
                        key, character, keyboardModifiers());
                }
            } catch (Throwable error) {
                fail("Keyboard input could not reach the browser.", error.getClass().getSimpleName());
            }
        }
    }

    private int keyboardModifiers() {
        int modifiers = 0;
        if (Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT)) {
            modifiers |= 0x40;
        }
        if (Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL)) {
            modifiers |= 0x80;
        }
        if (Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU)) {
            modifiers |= 0x200;
        }
        return modifiers;
    }

    private void closeBrowser() {
        if (browser != null && browserApi != null) {
            try {
                browserApi.getMethod("close").invoke(browser);
            } catch (Throwable ignored) {
                // MCEF may already have disposed the browser.
            }
        }
        browser = null;
    }

    @Override
    public void onGuiClosed() {
        closeBrowser();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
