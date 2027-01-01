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
    private final boolean returnToInterface;
    private boolean dragging;
    private boolean locked;
    private boolean returnScheduled;
    private boolean resizing;
    private int resizeCorner;
    private String selectedModule;
    private int scrollOffset;
    private double dragOffsetX;
    private double dragOffsetY;

    public ElyxHudEditorScreen() {
        this(false);
    }

    public ElyxHudEditorScreen(boolean returnToInterface) {
        this.returnToInterface = returnToInterface;
    }

    @Override
    public void initGui() {
        super.initGui();
        previousOverlayVisibility = modules.areOverlaysVisible();
        modules.setOverlaysVisible(true);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        modules.renderModules();
        drawRect(4, 4, SIDEBAR_WIDTH, height - 4, 0xD9101215);
        drawString(fontRendererObj, "ELYX HUD EDITOR", 12, 12, 0xFFE8C94B);
        drawString(fontRendererObj, "Select module; drag to move; Enter toggles.", 12, 25, 0xFFBBBBBB);

        drawRect(12, 44, 35, 60, 0xFF34373B);
        drawRect(41, 44, 64, 60, 0xFF34373B);
        drawRect(70, 44, 92, 60, 0xFF34373B);
        drawRect(94, 44, 116, 60, 0xFF34373B);
        drawRect(118, 44, 140, 60, 0xFF34373B);
        drawRect(SIDEBAR_WIDTH - 68, 44, SIDEBAR_WIDTH - 8, 60, 0xFF34373B);
        drawString(fontRendererObj, "-", 21, 48, 0xFFFFFFFF);
        drawString(fontRendererObj, "+", 49, 48, 0xFFFFFFFF);
        drawString(fontRendererObj, "R", 76, 48, 0xFFFFFFFF);
        drawString(fontRendererObj, "1:1", 99, 48, 0xFFFFFFFF);
        drawString(fontRendererObj, "V", 125, 48, 0xFFFFFFFF);
        drawString(fontRendererObj, locked ? "UNLOCK" : "LOCK",
            SIDEBAR_WIDTH - 72, 48, locked ? 0xFFFF8585 : 0xFFFFFFFF);
        if (selectedModule != null) {
            drawString(fontRendererObj, "Selected: " + selectedModule, 12, 68, 0xFFE8C94B);
        }

        List<String> allModules = modules.getAllModuleIds();
        int visibleRows = Math.max(0, (height - 102) / ROW_HEIGHT);
        int end = Math.min(allModules.size(), scrollOffset + visibleRows);
        for (int i = scrollOffset; i < end; i++) {
            int y = 88 + (i - scrollOffset) * ROW_HEIGHT;
            String id = allModules.get(i);
            boolean selected = id.equals(selectedModule);
            boolean enabled = modules.isEnabled(id);
            drawRect(10, y, SIDEBAR_WIDTH - 8, y + ROW_HEIGHT - 1,
                selected ? 0xFF44402C : 0xAA24272B);
            drawString(fontRendererObj, id, 16, y + 5,
                selected ? 0xFFFFE477 : 0xFFE0E0E0);
            drawString(fontRendererObj, enabled ? "ON" : "OFF",
                SIDEBAR_WIDTH - 42, y + 5, enabled ? 0xFFE8C94B : 0xFF999999);
        }
        if (allModules.isEmpty()) {
            drawString(fontRendererObj, "No modules found", 12, 88, 0xFFAAAAAA);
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
            drawRect(x - 3, y - 3, x + 3, y + 3, 0xFFFFFFFF);
            drawRect(x + w - 3, y - 3, x + w + 3, y + 3, 0xFFFFFFFF);
            drawRect(x - 3, y + h - 3, x + 3, y + h + 3, 0xFFFFFFFF);
            drawRect(x + w - 3, y + h - 3, x + w + 3, y + h + 3, 0xFFFFFFFF);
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
            if (mouseY >= 44 && mouseY < 61) {
                if (mouseX >= SIDEBAR_WIDTH - 68) {
                    locked = !locked;
                    if (selectedModule != null) {
                        try {
                            modules.setModuleLocked(selectedModule, locked);
                        } catch (IOException error) {
                            LOG.error("[ELYX-Modules] Could not save lock state", error);
                        }
                    }
                } else if (mouseX >= 70 && mouseX < 93) {
                    modules.resetModulePositions();
                } else if (mouseX >= 94 && mouseX < 117) {
                    if (selectedModule != null && !locked) {
                        try {
                            modules.resetModuleScale(selectedModule);
                        } catch (IOException error) {
                            LOG.error("[ELYX-Modules] Could not reset module scale", error);
                        }
                    }
                } else if (mouseX >= 118 && mouseX < 141) {
                    if (selectedModule != null) {
                        try {
                            modules.setModuleVisible(selectedModule,
                                !modules.isModuleVisible(selectedModule));
                            modules.saveChanges();
                        } catch (IOException error) {
                            LOG.error("[ELYX-Modules] Could not save visibility", error);
                        }
                    }
                } else if (selectedModule != null
                        && (mouseX < 38 || mouseX >= 41 && mouseX < 65)) {
                    if (locked) {
                        return;
                    }
                    double scale = modules.getModuleScale(selectedModule);
                    modules.updateModuleScale(selectedModule,
                        scale + (mouseX < 38 ? -0.1D : 0.1D));
                    modules.saveChanges();
                }
                return;
            }
            int index = scrollOffset + (mouseY - 88) / ROW_HEIGHT;
            List<String> allModules = modules.getAllModuleIds();
            if (mouseY >= 88 && index >= scrollOffset && index < allModules.size()) {
                selectedModule = allModules.get(index);
                if (mouseX >= SIDEBAR_WIDTH - 48) {
                    modules.toggleModule(selectedModule);
                }
            }
            return;
        }
        String hit = modules.findModuleAt(mouseX, mouseY);
        if (hit != null) {
            selectedModule = hit;
            if (!modules.isModuleLocked(hit)) {
                int x = (int) modules.getModuleX(hit);
                int y = (int) modules.getModuleY(hit);
                double scale = modules.getModuleScale(hit);
                int w = (int) (240.0D * scale);
                int h = (int) (120.0D * scale);
                if (mouseX >= x + w - 8 && mouseX <= x + w + 8
                        && mouseY >= y + h - 8 && mouseY <= y + h + 8) {
                    resizeCorner = 3;
                    resizing = true;
                    return;
                }
            }
            if (locked) {
                selectedModule = hit;
                return;
            }
            selectedModule = hit;
            dragOffsetX = mouseX - modules.getModuleX(hit);
            dragOffsetY = mouseY - modules.getModuleY(hit);
            dragging = true;
        }
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton,
            long timeSinceLastClick) {
        if (resizing && selectedModule != null) {
            int x = (int) modules.getModuleX(selectedModule);
            int y = (int) modules.getModuleY(selectedModule);
            double widthScale = (mouseX - x) / 240.0D;
            double heightScale = (mouseY - y) / 120.0D;
            modules.updateModuleScale(selectedModule,
                Math.max(widthScale, heightScale));
            return;
        }
        if (dragging && selectedModule != null) {
            modules.updateModulePosition(selectedModule, mouseX - dragOffsetX, mouseY - dragOffsetY);
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (dragging || resizing) {
            dragging = false;
            resizing = false;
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
            int rowCount = Math.max(1, (height - 102) / ROW_HEIGHT);
            int maxOffset = Math.max(0, modules.getAllModuleIds().size() - rowCount);
            scrollOffset = Math.max(0, Math.min(maxOffset, scrollOffset + (wheel < 0 ? 1 : -1)));
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == 1) {
            mc.displayGuiScreen(null);
            return;
        }
        if ((keyCode == 28 || keyCode == 57) && selectedModule != null) {
            modules.toggleModule(selectedModule);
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
        if (returnToInterface && mc != null && !returnScheduled) {
            returnScheduled = true;
            mc.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    mc.displayGuiScreen(new ElyxBrowserScreen());
                }
            });
        }
        super.onGuiClosed();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
