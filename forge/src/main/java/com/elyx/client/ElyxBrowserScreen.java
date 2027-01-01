package com.elyx.client;

import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;

import org.cef.browser.ElyxOsrBrowser;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/**
 * Full-screen ELYX HTML interface rendered into an OpenGL texture from JCEF's
 * off-screen browser. Mouse, keyboard and scroll input are forwarded to the page.
 */
public class ElyxBrowserScreen extends GuiScreen implements ElyxBrowserManager.Listener {
    private static final int ACCENT = 0xE8C94B;

    private final ElyxBrowserManager manager = ElyxBrowserManager.get();
    private ElyxOsrBrowser browser;

    private volatile boolean failed;
    private volatile String errorTitle = "";
    private volatile String errorDetail = "";
    private volatile boolean loading = true;
    private volatile String loadError;
    private volatile String lastConsoleError;

    private int browserWidth = 1;
    private int browserHeight = 1;

    private final int[] frameDimensions = new int[6];
    private final Rectangle popupRect = new Rectangle();
    private final int[] popupViewSize = new int[2];

    private int mainTexture;
    private int popupTexture;
    private int mainTexWidth;
    private int mainTexHeight;
    private int popupTexWidth;
    private int popupTexHeight;
    private long renderedSequence;
    private long renderedPopupSequence;

    private int lastMouseX = -1;
    private int lastMouseY = -1;

    private volatile ElyxBrowserManager.JsDialog incomingDialog;
    private ElyxBrowserManager.JsDialog activeDialog;
    private GuiTextField dialogField;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int okX;
    private int okY;
    private int okW = 80;
    private int okH = 22;
    private int cancelX = -1;
    private int cancelY = -1;
    private boolean initialized;
    private final boolean mainMenu;
    private final String pageName;

    public ElyxBrowserScreen() {
        this(false);
    }

    public ElyxBrowserScreen(boolean mainMenu) {
        this.mainMenu = mainMenu;
        this.pageName = mainMenu ? "index.html" : "clickgui.html";
    }

    public ElyxBrowserScreen(String pageName) {
        if (pageName == null || !("clickgui.html".equals(pageName)
                || "hud-editor.html".equals(pageName))) {
            throw new IllegalArgumentException("Unsupported in-game ELYX page: " + pageName);
        }
        this.mainMenu = false;
        this.pageName = pageName;
    }

    public boolean isHudEditor() {
        return "hud-editor.html".equals(pageName);
    }

    /** True only for the startup Main Menu replacement that shows index.html. */
    public boolean isMainMenu() {
        return mainMenu;
    }

    @Override
    public void initGui() {
        super.initGui();
        browserWidth = Math.max(1, mc.displayWidth);
        browserHeight = Math.max(1, mc.displayHeight);

        // Forge calls initGui again on window resize; keep browser, page and
        // any open JS dialog alive instead of rebuilding the screen state.
        if (initialized) {
            if (browser != null) {
                manager.setViewSize(browserWidth, browserHeight);
            }
            if (activeDialog != null) {
                layoutDialog();
            }
            return;
        }
        initialized = true;

        failed = false;
        errorTitle = "";
        errorDetail = "";
        loadError = null;
        lastConsoleError = null;
        loading = true;
        incomingDialog = null;
        activeDialog = null;
        dialogField = null;
        lastMouseX = -1;
        lastMouseY = -1;
        renderedSequence = 0L;
        renderedPopupSequence = 0L;

        manager.attach(this);
        try {
            browser = manager.ensureStarted(mc, browserWidth, browserHeight,
                pageName, !mainMenu);
            browser.setViewSize(browserWidth, browserHeight);
            manager.setFocused(true);
            loading = manager.isLoading();
        } catch (Throwable error) {
            browser = null;
            failed = true;
            errorTitle = "Could not start ELYX interface";
            errorDetail = ElyxBrowserManager.describe(error);
            loading = false;
        }
    }

    @Override
    public void updateScreen() {
        super.updateScreen();

        if (browser != null && !failed) {
            int dw = Math.max(1, mc.displayWidth);
            int dh = Math.max(1, mc.displayHeight);
            if (dw != browserWidth || dh != browserHeight) {
                browserWidth = dw;
                browserHeight = dh;
                manager.setViewSize(browserWidth, browserHeight);
            }
        }

        ElyxBrowserManager.JsDialog dialog = incomingDialog;
        if (dialog != null && activeDialog == null) {
            incomingDialog = null;
            openDialog(dialog);
        }

        if (activeDialog != null) {
            layoutDialog();
        }
        if (dialogField != null) {
            dialogField.updateCursorCounter();
        }
    }

    private void openDialog(ElyxBrowserManager.JsDialog dialog) {
        activeDialog = dialog;
        if (dialog.type == ElyxBrowserManager.JsDialog.TYPE_PROMPT) {
            dialogField = new GuiTextField(0, fontRendererObj, 0, 0, 200, 20);
            dialogField.setMaxStringLength(128);
            dialogField.setEnableBackgroundDrawing(true);
            dialogField.setTextColor(0xEEEEEE);
            dialogField.setDisabledTextColour(0x888888);
            dialogField.setText(dialog.defaultPrompt);
            dialogField.setFocused(true);
        } else {
            dialogField = null;
        }
        layoutDialog();
    }

    private void layoutDialog() {
        if (activeDialog == null) {
            return;
        }
        boolean prompt = activeDialog.type == ElyxBrowserManager.JsDialog.TYPE_PROMPT;
        panelW = Math.min(360, Math.max(260, width - 40));
        panelH = prompt ? 156 : 132;
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int buttonY = panelY + panelH - 16 - okH;
        okW = 80;
        okH = 22;
        okX = panelX + panelW - 16 - okW;
        okY = buttonY;
        if (activeDialog.type == ElyxBrowserManager.JsDialog.TYPE_ALERT) {
            cancelX = -1;
            cancelY = -1;
        } else {
            cancelX = okX - 8 - okW;
            cancelY = buttonY;
        }
        if (dialogField != null) {
            dialogField.xPosition = panelX + 16;
            dialogField.yPosition = panelY + 62;
            dialogField.width = panelW - 32;
            dialogField.height = 20;
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        if (failed || browser == null) {
            drawFailureScreen(mouseX, mouseY, partialTicks);
            return;
        }

        long paintedSequence = browser.getMainPaintedSequence();
        if (paintedSequence != 0L && paintedSequence != renderedSequence) {
            long sequence = browser.prepareFrame(renderedSequence, frameDimensions);
            if (sequence != 0L) {
                renderedSequence = sequence;
                if (frameDimensions[4] > 0 && frameDimensions[5] > 0) {
                    uploadMainTexture(frameDimensions[0], frameDimensions[1],
                        frameDimensions[2], frameDimensions[3],
                        frameDimensions[4], frameDimensions[5]);
                }
            }
        }
        long paintedPopupSequence = browser.getPopupPaintedSequence();
        if (paintedPopupSequence != 0L && paintedPopupSequence != renderedPopupSequence) {
            long popupSequence = browser.preparePopupFrame(renderedPopupSequence, frameDimensions);
            if (popupSequence != 0L) {
                renderedPopupSequence = popupSequence;
                if (frameDimensions[4] > 0 && frameDimensions[5] > 0) {
                    uploadPopupTexture(frameDimensions[0], frameDimensions[1],
                        frameDimensions[2], frameDimensions[3],
                        frameDimensions[4], frameDimensions[5]);
                }
            }
        }

        if (mainTexWidth > 0 && mainTexHeight > 0) {
            drawBrowser();
        } else {
            drawRect(0, 0, width, height, 0x55000000);
        }

        if (loading && activeDialog == null) {
            drawCenteredString(fontRendererObj, "Loading ELYX Client...", width / 2,
                height - 22, ACCENT);
        }
        if (loadError != null && activeDialog == null) {
            drawLoadError();
        }
        if (activeDialog != null) {
            layoutDialog();
            drawDialog(mouseX, mouseY);
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private void drawBrowser() {
        GlStateManager.pushMatrix();
        GlStateManager.disableDepth();
        GlStateManager.disableLighting();
        GlStateManager.enableBlend();
        // CEF off-screen frames use premultiplied alpha.
        GlStateManager.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlStateManager.disableAlpha();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.enableTexture2D();

        GlStateManager.bindTexture(mainTexture);
        drawTexturedRect(0.0F, 0.0F, width, height, 0.0F, 0.0F, 1.0F, 1.0F);

        if (popupTexWidth > 0 && popupTexHeight > 0
                && browser.getPopupGeometry(popupRect, popupViewSize)) {
            int viewW = popupViewSize[0];
            int viewH = popupViewSize[1];
            if (viewW > 0 && viewH > 0 && popupRect.width > 0 && popupRect.height > 0) {
                float px = (float) popupRect.x * width / viewW;
                float py = (float) popupRect.y * height / viewH;
                float pw = (float) popupRect.width * width / viewW;
                float ph = (float) popupRect.height * height / viewH;
                GlStateManager.bindTexture(popupTexture);
                drawTexturedRect(px, py, pw, ph, 0.0F, 0.0F, 1.0F, 1.0F);
            }
        }

        GlStateManager.bindTexture(0);
        GlStateManager.disableBlend();
        GlStateManager.enableAlpha();
        GlStateManager.enableDepth();
        GlStateManager.enableLighting();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.popMatrix();
    }

    static void drawTexturedRect(float x, float y, float w, float h,
            float u0, float v0, float u1, float v1) {
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer renderer = tessellator.getWorldRenderer();
        renderer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        renderer.pos(x, y + h, 0.0D).tex(u0, v1).color(255, 255, 255, 255).endVertex();
        renderer.pos(x + w, y + h, 0.0D).tex(u1, v1).color(255, 255, 255, 255).endVertex();
        renderer.pos(x + w, y, 0.0D).tex(u1, v0).color(255, 255, 255, 255).endVertex();
        renderer.pos(x, y, 0.0D).tex(u0, v0).color(255, 255, 255, 255).endVertex();
        tessellator.draw();
    }

    private void uploadMainTexture(int fullWidth, int fullHeight, int x, int y,
            int regionWidth, int regionHeight) {
        if (mainTexture == 0) {
            mainTexture = GL11.glGenTextures();
        }
        boolean recreate = fullWidth != mainTexWidth || fullHeight != mainTexHeight;
        uploadTexture(mainTexture, browser.getUploadBuffer(), fullWidth, fullHeight,
            x, y, regionWidth, regionHeight, recreate);
        mainTexWidth = fullWidth;
        mainTexHeight = fullHeight;
    }

    private void uploadPopupTexture(int fullWidth, int fullHeight, int x, int y,
            int regionWidth, int regionHeight) {
        if (popupTexture == 0) {
            popupTexture = GL11.glGenTextures();
        }
        boolean recreate = fullWidth != popupTexWidth || fullHeight != popupTexHeight;
        uploadTexture(popupTexture, browser.getPopupUploadBuffer(), fullWidth, fullHeight,
            x, y, regionWidth, regionHeight, recreate);
        popupTexWidth = fullWidth;
        popupTexHeight = fullHeight;
    }

    static void uploadTexture(int texture, ByteBuffer pixels, int fullWidth, int fullHeight,
            int x, int y, int regionWidth, int regionHeight, boolean recreate) {
        if (pixels == null || fullWidth <= 0 || fullHeight <= 0
                || regionWidth <= 0 || regionHeight <= 0) {
            return;
        }
        GlStateManager.bindTexture(texture);
        GlStateManager.resetColor();
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        if (recreate) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA,
                fullWidth, fullHeight, 0, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, pixels);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } else {
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, regionWidth, regionHeight,
                GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, pixels);
        }
        GlStateManager.bindTexture(0);
    }

    private void drawLoadError() {
        String message = "ELYX page error: " + loadError;
        List<String> lines = fontRendererObj.listFormattedStringToWidth(message,
            Math.max(120, width - 40));
        int boxHeight = 18 + Math.min(lines.size(), 5) * 11;
        drawRect(16, 16, width - 16, 16 + boxHeight, 0xC0121416);
        drawRect(16, 16, width - 16, 17, 0xFFE05A5A);
        int y = 24;
        for (int i = 0; i < lines.size() && i < 5; i++) {
            fontRendererObj.drawString(lines.get(i), 26, y, 0xFFFF8888);
            y += 11;
        }
    }

    private void drawDialog(int mouseX, int mouseY) {
        drawRect(0, 0, width, height, 0x88000000);
        drawRect(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, 0xFFE8C94B);
        drawRect(panelX, panelY, panelX + panelW, panelY + panelH, 0xF0202225);
        drawRect(panelX + 1, panelY + 1, panelX + panelW - 1, panelY + 2, 0x40FFFFFF);

        fontRendererObj.drawString("ELYX CLIENT", panelX + 16, panelY + 12, ACCENT);
        String title;
        switch (activeDialog.type) {
            case ElyxBrowserManager.JsDialog.TYPE_PROMPT:
                title = "PROFILE NAME";
                break;
            case ElyxBrowserManager.JsDialog.TYPE_CONFIRM:
                title = "CONFIRM";
                break;
            default:
                title = "MESSAGE";
                break;
        }
        fontRendererObj.drawString(title, panelX + 16, panelY + 26, 0xFFFFFF);

        String message = activeDialog.message;
        if (message != null && !message.isEmpty()) {
            List<String> lines = fontRendererObj.listFormattedStringToWidth(message,
                panelW - 32);
            int textY = panelY + 40;
            for (int i = 0; i < lines.size() && i < 2; i++) {
                fontRendererObj.drawString(lines.get(i), panelX + 16, textY, 0xCCCCCC);
                textY += 10;
            }
        }

        if (dialogField != null) {
            dialogField.drawTextBox();
        }

        boolean okHover = mouseX >= okX && mouseX < okX + okW
            && mouseY >= okY && mouseY < okY + okH;
        drawDialogButton(okX, okY, okW, okH, "OK", okHover, true);
        if (cancelX >= 0) {
            boolean cancelHover = mouseX >= cancelX && mouseX < cancelX + okW
                && mouseY >= cancelY && mouseY < cancelY + okH;
            drawDialogButton(cancelX, cancelY, okW, okH, "CANCEL", cancelHover, false);
        }
    }

    private void drawDialogButton(int x, int y, int w, int h, String label,
            boolean hover, boolean primary) {
        int background;
        if (primary) {
            background = hover ? 0xFFFFE06A : 0xFFE8C94B;
        } else {
            background = hover ? 0xFF3A3D42 : 0xFF2B2E32;
        }
        drawRect(x, y, x + w, y + h, background);
        if (!primary) {
            drawRect(x, y, x + w, y + 1, 0xFF5A5E64);
            drawRect(x, y + h - 1, x + w, y + h, 0xFF15171A);
        }
        drawCenteredString(fontRendererObj, label, x + w / 2, y + (h - 8) / 2,
            primary ? 0xFF171717 : 0xFFEEEEEE);
    }

    private void drawFailureScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRendererObj, "ELYX CLIENT", width / 2, height / 2 - 70, ACCENT);
        drawCenteredString(fontRendererObj, errorTitle, width / 2, height / 2 - 44, 0xFFFFFF);
        List<String> lines = fontRendererObj.listFormattedStringToWidth(
            errorDetail == null ? "" : errorDetail, Math.max(180, width - 80));
        int y = height / 2 - 22;
        for (int i = 0; i < lines.size() && i < 10; i++) {
            drawCenteredString(fontRendererObj, lines.get(i), width / 2, y, 0xBBBBBB);
            y += 12;
        }
        drawCenteredString(fontRendererObj, "Press ESC to close", width / 2, height - 24, 0x999999);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    public void handleMouseInput() throws IOException {
        if (activeDialog != null) {
            handleDialogMouse();
            return;
        }
        if (browser == null || failed) {
            return;
        }

        int displayW = Math.max(1, mc.displayWidth);
        int displayH = Math.max(1, mc.displayHeight);
        int x = clamp(Mouse.getEventX(), 0, displayW - 1);
        int y = clamp(displayH - Mouse.getEventY() - 1, 0, displayH - 1);
        int dx = Mouse.getEventDX();
        int dy = Mouse.getEventDY();
        int wheel = Mouse.getEventDWheel();
        int button = Mouse.getEventButton();
        boolean buttonState = Mouse.getEventButtonState();
        int modifiers = mouseModifiers();
        boolean moved = x != lastMouseX || y != lastMouseY || dx != 0 || dy != 0;

        if (wheel != 0) {
            if (moved) {
                lastMouseX = x;
                lastMouseY = y;
                browser.mouseMoved(x, y, modifiers, anyMouseButtonDown());
            }
            int notches = wheel / 120;
            if (notches == 0) {
                notches = wheel > 0 ? 1 : -1;
            }
            // LWJGL reports positive deltas for wheel-up; AWT/CEF expects negative rotation.
            browser.mouseWheel(x, y, modifiers, -notches);
        } else if (button != -1) {
            lastMouseX = x;
            lastMouseY = y;
            int awtButton = toAwtButton(button);
            if (awtButton != 0) {
                int mask = buttonMask(awtButton);
                if (buttonState) {
                    browser.mousePressed(x, y, modifiers | mask, awtButton, 1);
                } else {
                    browser.mouseReleased(x, y, modifiers & ~mask, awtButton, 1);
                }
            }
        } else if (moved) {
            lastMouseX = x;
            lastMouseY = y;
            browser.mouseMoved(x, y, modifiers, anyMouseButtonDown());
        }
    }

    private void handleDialogMouse() {
        int button = Mouse.getEventButton();
        if (button != 0 || !Mouse.getEventButtonState()) {
            return;
        }
        int gx = Mouse.getEventX() * width / Math.max(1, mc.displayWidth);
        int gy = height - Mouse.getEventY() * height / Math.max(1, mc.displayHeight) - 1;
        layoutDialog();
        if (inside(gx, gy, okX, okY, okW, okH)) {
            acceptDialog();
        } else if (cancelX >= 0 && inside(gx, gy, cancelX, cancelY, okW, okH)) {
            cancelDialog();
        } else if (dialogField != null) {
            dialogField.mouseClicked(gx, gy, 0);
        }
    }

    private static boolean inside(int x, int y, int bx, int by, int bw, int bh) {
        return x >= bx && x < bx + bw && y >= by && y < by + bh;
    }

    @Override
    public void handleKeyboardInput() throws IOException {
        if (activeDialog != null) {
            handleDialogKeyboard();
            return;
        }

        int key = Keyboard.getEventKey();
        boolean pressed = Keyboard.getEventKeyState();
        char ch = Keyboard.getEventCharacter();

        if (browser == null || failed) {
            if (pressed && key == Keyboard.KEY_ESCAPE) {
                mc.displayGuiScreen(null);
            }
            return;
        }

        if (pressed && key == Keyboard.KEY_ESCAPE && isHudEditor()) {
            mc.displayGuiScreen(new ElyxBrowserScreen());
            return;
        }

        if (pressed && key == Keyboard.KEY_ESCAPE && !mainMenu) {
            if (manager.isHtmlModalOpen()) {
                // Let the page close its open modal; the next ESC closes the screen.
            } else {
                mc.displayGuiScreen(null);
                return;
            }
        }

        int awtKey = ElyxKeyMapper.toAwtKeyCode(key);
        int scanCode = ElyxKeyMapper.toWindowsScanCode(key);
        int modifiers = keyboardModifiers();

        if (pressed) {
            browser.keyPressed(awtKey, scanCode, ch, modifiers);
            if (ch != KeyEvent.CHAR_UNDEFINED && ch != 0) {
                browser.keyTyped(scanCode, ch, modifiers);
            }
        } else {
            browser.keyReleased(awtKey, scanCode, ch, modifiers);
        }
    }

    private void handleDialogKeyboard() {
        if (!Keyboard.getEventKeyState()) {
            return;
        }
        int key = Keyboard.getEventKey();
        char ch = Keyboard.getEventCharacter();
        if (key == Keyboard.KEY_ESCAPE) {
            cancelDialog();
            return;
        }
        if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            acceptDialog();
            return;
        }
        if (dialogField != null) {
            boolean handled = dialogField.textboxKeyTyped(ch, key);
            if (!handled) {
                if (key == Keyboard.KEY_DELETE) {
                    dialogField.deleteFromCursor(1);
                } else if (key == Keyboard.KEY_LEFT) {
                    dialogField.moveCursorBy(-1);
                } else if (key == Keyboard.KEY_RIGHT) {
                    dialogField.moveCursorBy(1);
                } else if (key == Keyboard.KEY_HOME) {
                    dialogField.setCursorPositionZero();
                } else if (key == Keyboard.KEY_END) {
                    dialogField.setCursorPositionEnd();
                }
            }
        }
    }

    private void acceptDialog() {
        if (activeDialog == null) {
            return;
        }
        String text = dialogField == null ? "" : dialogField.getText();
        ElyxBrowserManager.JsDialog dialog = activeDialog;
        activeDialog = null;
        dialogField = null;
        dialog.continueWith(true, text);
    }

    private void cancelDialog() {
        if (activeDialog == null) {
            return;
        }
        ElyxBrowserManager.JsDialog dialog = activeDialog;
        activeDialog = null;
        dialogField = null;
        dialog.continueWith(false, "");
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    private static int toAwtButton(int lwjglButton) {
        switch (lwjglButton) {
            case 0: return MouseEvent.BUTTON1;
            case 1: return MouseEvent.BUTTON3;
            case 2: return MouseEvent.BUTTON2;
            default: return 0;
        }
    }

    private static int buttonMask(int awtButton) {
        switch (awtButton) {
            case MouseEvent.BUTTON1: return InputEvent.BUTTON1_DOWN_MASK;
            case MouseEvent.BUTTON2: return InputEvent.BUTTON2_DOWN_MASK;
            case MouseEvent.BUTTON3: return InputEvent.BUTTON3_DOWN_MASK;
            default: return 0;
        }
    }

    private static int mouseModifiers() {
        int modifiers = keyboardModifiers();
        if (Mouse.isButtonDown(0)) {
            modifiers |= InputEvent.BUTTON1_DOWN_MASK;
        }
        if (Mouse.isButtonDown(2)) {
            modifiers |= InputEvent.BUTTON2_DOWN_MASK;
        }
        if (Mouse.isButtonDown(1)) {
            modifiers |= InputEvent.BUTTON3_DOWN_MASK;
        }
        return modifiers;
    }

    private static boolean anyMouseButtonDown() {
        return Mouse.isButtonDown(0) || Mouse.isButtonDown(1) || Mouse.isButtonDown(2);
    }

    private static int keyboardModifiers() {
        int modifiers = 0;
        if (Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT)) {
            modifiers |= InputEvent.SHIFT_DOWN_MASK;
        }
        if (Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL)) {
            modifiers |= InputEvent.CTRL_DOWN_MASK;
        }
        if (Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU)) {
            modifiers |= InputEvent.ALT_DOWN_MASK;
        }
        if (Keyboard.isKeyDown(Keyboard.KEY_LMETA) || Keyboard.isKeyDown(Keyboard.KEY_RMETA)) {
            modifiers |= InputEvent.META_DOWN_MASK;
        }
        return modifiers;
    }

    @Override
    public void onLoadState(boolean isLoading, boolean canGoBack, boolean canGoForward) {
        loading = isLoading;
        if (isLoading) {
            loadError = null;
        }
    }

    @Override
    public void onLoadError(String errorCode, String errorText, String failedUrl) {
        loading = false;
        loadError = errorText + " (" + errorCode + ")";
    }

    @Override
    public void onConsoleMessage(String message, String source, int line, boolean error) {
        if (error) {
            lastConsoleError = message;
        }
    }

    @Override
    public void onJsDialog(ElyxBrowserManager.JsDialog dialog) {
        incomingDialog = dialog;
    }

    @Override
    public void onBrowserClosed() {
        failed = true;
        errorTitle = "The browser was closed";
        errorDetail = "Reopen the ELYX interface with Right Shift.";
    }

    @Override
    public void onGuiClosed() {
        if (activeDialog != null) {
            cancelDialog();
        }
        if (incomingDialog != null) {
            incomingDialog.cancel();
            incomingDialog = null;
        }
        manager.detach(this);
        if (browser != null) {
            manager.setFocused(false);
        }
        if (mainTexture != 0) {
            GlStateManager.deleteTexture(mainTexture);
            mainTexture = 0;
        }
        if (popupTexture != 0) {
            GlStateManager.deleteTexture(popupTexture);
            popupTexture = 0;
        }
        mainTexWidth = 0;
        mainTexHeight = 0;
        popupTexWidth = 0;
        popupTexHeight = 0;
        initialized = false;
        super.onGuiClosed();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
