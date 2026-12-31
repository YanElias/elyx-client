package com.elyx.client;

import java.io.IOException;
import java.util.List;

import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Mouse;

@SideOnly(Side.CLIENT)
public final class ElyxHudEditorScreen extends GuiScreen {
    private static final int SIDEBAR_WIDTH = 164;
    private static final int ROW_HEIGHT = 18;
    private static final Logger LOG = LogManager.getLogger();

    private final ElyxModuleManager modules = ElyxModuleManager.get();
    private boolean previousOverlayVisibility;
    private boolean dragging;
    private String selectedModule;
    private int scrollOffset;
    private double dragOffsetX;
    private double dragOffsetY;

    @Override
    public void initGui() {
        previousOverlayVisibility = modules.areOverlaysVisible();
        modules.setOverlaysVisible(true);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        modules.renderModules();
        drawRect(4, 4, SIDEBAR_WIDTH, height - 4, 0xD9101215);
        drawString(fontRendererObj, "ELYX HUD EDITOR", 12, 12, 0xFFE8C94B);
        drawString(fontRendererObj, "Select a module, drag it, then save.", 12, 25, 0xFFBBBBBB);

        drawRect(12, 44, 35, 60, 0xFF34373B);
        drawRect(41, 44, 64, 60, 0xFF34373B);
        drawString(fontRendererObj, "-", 21, 48, 0xFFFFFFFF);
        drawString(fontRendererObj, "+", 49, 48, 0xFFFFFFFF);
        if (selectedModule != null) {
            drawString(fontRendererObj, selectedModule, 72, 48, 0xFFE8C94B);
        }

        List<String> enabled = modules.getEnabledModuleIds();
        int visibleRows = Math.max(0, (height - 82) / ROW_HEIGHT);
        int end = Math.min(enabled.size(), scrollOffset + visibleRows);
        for (int i = scrollOffset; i < end; i++) {
            int y = 68 + (i - scrollOffset) * ROW_HEIGHT;
            boolean selected = enabled.get(i).equals(selectedModule);
            drawRect(10, y, SIDEBAR_WIDTH - 8, y + ROW_HEIGHT - 1,
                selected ? 0xFF44402C : 0xAA24272B);
            drawString(fontRendererObj, enabled.get(i), 16, y + 5,
                selected ? 0xFFFFE477 : 0xFFE0E0E0);
        }
        if (enabled.isEmpty()) {
            drawString(fontRendererObj, "No active modules", 12, 72, 0xFFAAAAAA);
        }

        if (selectedModule != null && modules.isEnabled(selectedModule)) {
            int x = (int) modules.getModuleX(selectedModule);
            int y = (int) modules.getModuleY(selectedModule);
            int w = Math.max(1, (int) (240.0D * modules.getModuleScale(selectedModule)));
            int h = Math.max(1, (int) (120.0D * modules.getModuleScale(selectedModule)));
            drawRect(x, y, x + w, y + 1, 0xFFFFE477);
            drawRect(x, y + h - 1, x + w, y + h, 0xFFFFE477);
            drawRect(x, y, x + 1, y + h, 0xFFFFE477);
            drawRect(x + w - 1, y, x + w, y + h, 0xFFFFE477);
        }

        drawString(fontRendererObj, "F7: editor  |  ESC: close", 12, height - 18, 0xFFAAAAAA);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (mouseButton != 0) {
            super.mouseClicked(mouseX, mouseY, mouseButton);
            return;
        }
        if (mouseX < SIDEBAR_WIDTH) {
            if (mouseY >= 44 && mouseY < 61 && selectedModule != null) {
                double scale = modules.getModuleScale(selectedModule);
                modules.updateModuleScale(selectedModule, scale + (mouseX < 38 ? -0.1D : 0.1D));
                modules.saveChanges();
                return;
            }
            int index = scrollOffset + (mouseY - 68) / ROW_HEIGHT;
            List<String> enabled = modules.getEnabledModuleIds();
            if (mouseY >= 68 && index >= scrollOffset && index < enabled.size()) {
                selectedModule = enabled.get(index);
            }
            return;
        }
        String hit = modules.findModuleAt(mouseX, mouseY);
        if (hit != null) {
            selectedModule = hit;
            dragOffsetX = mouseX - modules.getModuleX(hit);
            dragOffsetY = mouseY - modules.getModuleY(hit);
            dragging = true;
        }
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton,
            long timeSinceLastClick) {
        if (dragging && selectedModule != null) {
            modules.updateModulePosition(selectedModule, mouseX - dragOffsetX, mouseY - dragOffsetY);
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (dragging) {
            dragging = false;
            try {
                modules.saveChanges();
            } catch (IOException error) {
                LOG.error("[ELYX-Modules] Could not save dragged module position", error);
            }
        }
        super.mouseReleased(mouseX, mouseY, state);
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0) {
            int rowCount = Math.max(1, (height - 82) / ROW_HEIGHT);
            int maxOffset = Math.max(0, modules.getEnabledModuleIds().size() - rowCount);
            scrollOffset = Math.max(0, Math.min(maxOffset, scrollOffset + (wheel < 0 ? 1 : -1)));
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == 1) {
            mc.displayGuiScreen(null);
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    @Override
    public void onGuiClosed() {
        modules.setOverlaysVisible(previousOverlayVisibility);
        try {
            modules.saveChanges();
        } catch (IOException error) {
            LOG.error("[ELYX-Modules] Could not save HUD editor state", error);
        }
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
