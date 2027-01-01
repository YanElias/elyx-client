package com.elyx.client;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiSelectWorld;
import net.minecraft.client.gui.GuiOptions;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.boss.BossStatus;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent.Pre;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.ElyxOsrBrowser;
import org.cef.callback.CefQueryCallback;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

/**
 * Manages isolated OSR pages and their per-module state. Only enabled modules
 * own a browser; every browser shares the single JCEF application and client.
 */
public final class ElyxModuleManager implements ElyxBrowserManager.JsBridgeHandler {
    private static final int MODULE_VIEW_WIDTH = 384;
    private static final int MODULE_VIEW_HEIGHT = 256;
    private static final long DATA_UPDATE_INTERVAL_MS = 100L;
    private static final long CPS_WINDOW_MS = 1000L;
    private static final ElyxModuleManager INSTANCE = new ElyxModuleManager();
    private static final Logger LOG = LogManager.getLogger();
    private static final KeyBinding ZOOM_KEY =
        new KeyBinding("key.elyx.zoom", Keyboard.KEY_C, "key.categories.elyx");
    private static final KeyBinding SPRINT_TOGGLE_KEY =
        new KeyBinding("key.elyx.sprintToggle", Keyboard.KEY_V, "key.categories.elyx");
    private static final KeyBinding SNEAK_TOGGLE_KEY =
        new KeyBinding("key.elyx.sneakToggle", Keyboard.KEY_N, "key.categories.elyx");
    private static final KeyBinding WAYPOINT_KEY =
        new KeyBinding("key.elyx.addWaypoint", Keyboard.KEY_P, "key.categories.elyx");
    private static final KeyBinding SCREENSHOT_KEY =
        new KeyBinding("key.elyx.screenshot", Keyboard.KEY_F9, "key.categories.elyx");

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final JsonParser JSON_PARSER = new JsonParser();
    private static final SimpleDateFormat CLOCK_FORMAT =
        new SimpleDateFormat("HH:mm:ss", Locale.ROOT);

    private static final class ModuleState {
        boolean enabled;
        double x = -1.0D;
        double y = -1.0D;
        double scale = 1.0D;
        boolean visible = true;
        boolean locked;
        Map<String, Object> config = new LinkedHashMap<String, Object>();

        transient ElyxOsrBrowser browser;
        transient String url;
        transient int texture;
        transient int textureWidth;
        transient int textureHeight;
        transient long renderedSequence;
        transient String lastUpdateScript;
    }

    private final Map<String, ModuleState> states = new LinkedHashMap<String, ModuleState>();
    private final Deque<Long> leftClicks = new ArrayDeque<Long>();
    private final Deque<Long> rightClicks = new ArrayDeque<Long>();
    private final int[] uploadMeta = new int[6];
    private final ElyxBrowserManager browserManager = ElyxBrowserManager.get();

    private Minecraft minecraft;
    private File settingsFile;
    private File profilesFile;
    private final Map<String, JsonObject> profiles =
        new LinkedHashMap<String, JsonObject>();
    private long startedAt;
    private long lastDataUpdate;
    private int scaleFactor = 1;
    private int viewportWidth = 1;
    private int viewportHeight = 1;
    private ScaledResolution scaledResolution;
    private int scaledDisplayWidth = -1;
    private int scaledDisplayHeight = -1;
    private int scaledGuiScale = -1;
    private List<String> allModuleIds;
    private boolean initialized;
    private boolean keyBindingsRegistered;
    private boolean overlaysVisible = true;
    private boolean sprintLatched;
    private boolean sneakLatched;
    private Float originalGamma;
    private Float originalFov;
    private Integer originalFpsLimit;
    private Integer originalParticleSetting;
    private Integer originalRenderDistance;

    private ElyxModuleManager() {
    }

    public static ElyxModuleManager get() {
        return INSTANCE;
    }

    public void registerKeyBindings() {
        if (keyBindingsRegistered) {
            return;
        }
        ClientRegistry.registerKeyBinding(ZOOM_KEY);
        ClientRegistry.registerKeyBinding(SPRINT_TOGGLE_KEY);
        ClientRegistry.registerKeyBinding(SNEAK_TOGGLE_KEY);
        ClientRegistry.registerKeyBinding(WAYPOINT_KEY);
        ClientRegistry.registerKeyBinding(SCREENSHOT_KEY);
        keyBindingsRegistered = true;
    }

    public void initialize(Minecraft mc) throws IOException {
        if (initialized) {
            return;
        }
        minecraft = mc;
        startedAt = System.currentTimeMillis();
        File configDir = new File(mc.mcDataDir, "config/elyx");
        if (!configDir.isDirectory() && !configDir.mkdirs()) {
            throw new IOException("Could not create ELYX configuration directory: " + configDir);
        }
        settingsFile = new File(configDir, "modules.json");
        profilesFile = new File(configDir, "profiles.json");
        if (settingsFile.isFile()) {
            String json = new String(Files.readAllBytes(settingsFile.toPath()), StandardCharsets.UTF_8);
            try {
                Map<String, ModuleState> saved = GSON.fromJson(json,
                    new TypeToken<Map<String, ModuleState>>() { }.getType());
                if (saved != null) {
                    states.putAll(saved);
                }
            } catch (JsonSyntaxException error) {
                throw new IOException("Invalid ELYX module configuration: " + settingsFile, error);
            }
        }
        for (String id : browserManager.getModuleIds()) {
            if (!states.containsKey(id) || states.get(id) == null) {
                states.put(id, new ModuleState());
            }
        }
        if (profilesFile.isFile()) {
            try {
                Map<String, JsonObject> savedProfiles = GSON.fromJson(
                    new String(Files.readAllBytes(profilesFile.toPath()), StandardCharsets.UTF_8),
                    new TypeToken<Map<String, JsonObject>>() { }.getType());
                if (savedProfiles != null) {
                    profiles.putAll(savedProfiles);
                }
            } catch (JsonSyntaxException error) {
                throw new IOException("Invalid ELYX profile configuration: " + profilesFile, error);
            }
        }
        browserManager.setJsBridgeHandler(this);
        initialized = true;
    }

    public void setOverlaysVisible(boolean visible) {
        overlaysVisible = visible;
    }

    public boolean areOverlaysVisible() {
        return overlaysVisible;
    }

    public boolean isEnabled(String id) {
        ModuleState state = states.get(id);
        return state != null && state.enabled;
    }

    public void setModule(String id, boolean enabled, Map<String, Object> config)
            throws IOException {
        ModuleState state = states.get(id);
        if (state == null) {
            throw new IllegalArgumentException("Unknown ELYX module: " + id);
        }
        boolean configChanged = updateModuleConfig(id, state, config);
        boolean enabledChanged = applyModuleEnabled(id, state, enabled);
        if (enabledChanged) {
            saveSettings();
            syncMainInterfaceState(id, state);
        } else if (configChanged) {
            saveSettings();
        }
    }

    private boolean updateModuleConfig(String id, ModuleState state,
            Map<String, Object> config) {
        if (config == null) {
            return false;
        }
        Object waypoints = state.config.get("waypoints");
        Map<String, Object> nextConfig = new LinkedHashMap<String, Object>(config);
        if ("waypoints".equals(id) && !nextConfig.containsKey("waypoints")
                && waypoints != null) {
            nextConfig.put("waypoints", waypoints);
        }
        if (state.config.equals(nextConfig)) {
            return false;
        }
        state.config = nextConfig;
        return true;
    }

    private boolean applyModuleEnabled(String id, ModuleState state, boolean enabled)
            throws IOException {
        if (state.enabled == enabled) {
            if (enabled) {
                ensureBrowser(id, state);
            }
            return false;
        }
        state.enabled = enabled;
        if (enabled) {
            try {
                ensureBrowser(id, state);
            } catch (IOException error) {
                state.enabled = false;
                throw error;
            }
        } else {
            closeBrowser(state);
            restoreFeatureIfNeeded(id);
        }
        return true;
    }

    private void syncMainInterfaceState(String id, ModuleState state) {
        CefBrowser mainBrowser = browserManager.getBrowser();
        if (mainBrowser == null || !mainBrowser.hasDocument()) {
            return;
        }
        String script = "if(window.ELYXUpdateModuleFromJava){window.ELYXUpdateModuleFromJava("
            + GSON.toJson(id) + "," + state.enabled + "," + GSON.toJson(state.config) + ");}";
        mainBrowser.executeJavaScript(script, mainBrowser.getURL(), 0);
    }

    @Override
    public boolean onQuery(CefBrowser browser, String request, CefQueryCallback callback) {
        JsonObject message;
        try {
            JsonElement parsed = JSON_PARSER.parse(request);
            if (!parsed.isJsonObject()) {
                callback.failure(400, "Expected a JSON object");
                return true;
            }
            if (!browser.equals(browserManager.getBrowser())) {
                callback.failure(403, "Only the ELYX interface can change modules");
                return true;
            }
            message = parsed.getAsJsonObject();
        } catch (JsonSyntaxException error) {
            callback.failure(400, "Invalid bridge request JSON");
            return true;
        }
        if (!message.has("action") || !message.get("action").isJsonPrimitive()
                || !message.get("action").getAsJsonPrimitive().isString()) {
            callback.failure(400, "Bridge action is missing or invalid");
            return true;
        }
        String action = message.get("action").getAsString();
        if ("getCosmetics".equals(action)) {
            minecraft.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    JsonObject snapshot = new JsonObject();
                    snapshot.addProperty("elyxCape",
                        ElyxCosmeticManager.get().isCapeEquipped());
                    callback.success(snapshot.toString());
                }
            });
            return true;
        }
        if ("cosmetic".equals(action)) {
            if (!message.has("id") || !message.get("id").isJsonPrimitive()
                    || !message.get("id").getAsJsonPrimitive().isString()
                    || !message.has("equipped") || !message.get("equipped").isJsonPrimitive()
                    || !message.get("equipped").getAsJsonPrimitive().isBoolean()) {
                callback.failure(400, "Cosmetic request is incomplete or invalid");
                return true;
            }
            final String cosmeticId = message.get("id").getAsString();
            final boolean equipped = message.get("equipped").getAsBoolean();
            minecraft.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    try {
                        if ("elyx-cape".equals(cosmeticId)) {
                            ElyxCosmeticManager.get().setCapeEquipped(equipped);
                            callback.success("ok");
                        } else {
                            callback.failure(404, "Unknown ELYX cosmetic: " + cosmeticId);
                        }
                    } catch (Exception error) {
                        callback.failure(500, error.getMessage());
                    }
                }
            });
            return true;
        }
        if ("getProfiles".equals(action)) {
            minecraft.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    callback.success(GSON.toJson(profiles));
                }
            });
            return true;
        }
        if ("profileCreate".equals(action) || "profileUpdate".equals(action)
                || "profileDuplicate".equals(action) || "profileDelete".equals(action)
                || "profileLoad".equals(action)) {
            if (!message.has("name") || !message.get("name").isJsonPrimitive()
                    || !message.get("name").getAsJsonPrimitive().isString()) {
                callback.failure(400, "Profile name is missing");
                return true;
            }
            final String profileName = message.get("name").getAsString();
            final JsonObject profileData =
                message.has("data") && message.get("data").isJsonObject()
                    ? message.get("data").getAsJsonObject() : null;
            final String profileAction = action;
            minecraft.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    try {
                        if ("profileCreate".equals(profileAction)
                                || "profileUpdate".equals(profileAction)) {
                            if (profileData == null) {
                                callback.failure(400, "Profile data is missing");
                                return;
                            }
                            profiles.put(profileName, profileData);
                            saveProfiles();
                            callback.success(profileData.toString());
                        } else if ("profileDuplicate".equals(profileAction)) {
                            JsonObject source = profiles.get(profileName);
                            if (source == null) {
                                callback.failure(404, "Unknown profile");
                                return;
                            }
                            String copyName = message.has("copyName")
                                && message.get("copyName").isJsonPrimitive()
                                ? message.get("copyName").getAsString() : profileName + " (Copy)";
                            profiles.put(copyName, GSON.fromJson(source, JsonObject.class));
                            saveProfiles();
                            callback.success(GSON.toJson(profiles));
                        } else if ("profileDelete".equals(profileAction)) {
                            profiles.remove(profileName);
                            saveProfiles();
                            callback.success(GSON.toJson(profiles));
                        } else {
                            JsonObject source = profiles.get(profileName);
                            if (source == null) {
                                callback.failure(404, "Unknown profile");
                                return;
                            }
                            callback.success(source.toString());
                        }
                    } catch (IOException error) {
                        callback.failure(500, error.getMessage());
                    }
                }
            });
            return true;
        }
        if ("getModules".equals(action)) {
            if (!browser.equals(browserManager.getBrowser())) {
                callback.failure(403, "Only the ELYX interface can read module state");
                return true;
            }
            minecraft.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    callback.success(GSON.toJson(moduleSnapshot()));
                }
            });
            return true;
        }
        if (!"module".equals(action)) {
            if (!browser.equals(browserManager.getBrowser())) {
                callback.failure(403, "Only the ELYX interface can invoke client actions");
                return true;
            }
            if (!"closeInterface".equals(action) && !"openHudEditor".equals(action)
                    && !"openSingleplayer".equals(action) && !"openMultiplayer".equals(action)
                    && !"openOptions".equals(action) && !"quitGame".equals(action)
                    && !"openClickGui".equals(action) && !"resetHudLayout".equals(action)) {
                callback.failure(400, "Unsupported ELYX client action: " + action);
                return true;
            }
            scheduleClientAction(action, callback);
            return true;
        }
        if (!message.has("id") || !message.get("id").isJsonPrimitive()
                || !message.get("id").getAsJsonPrimitive().isString()
                || !message.has("enabled") || !message.get("enabled").isJsonPrimitive()
                || !message.get("enabled").getAsJsonPrimitive().isBoolean()
                || (message.has("config") && !message.get("config").isJsonObject())) {
            callback.failure(400, "Module request is incomplete or invalid");
            return true;
        }
        final String id = message.get("id").getAsString();
        if (!states.containsKey(id)) {
            callback.failure(404, "Unknown ELYX module: " + id);
            return true;
        }
        final boolean enabled = message.get("enabled").getAsBoolean();
        final Map<String, Object> config = parseConfig(message.get("config"));
        minecraft.addScheduledTask(new Runnable() {
            @Override
            public void run() {
                try {
                    ModuleState state = states.get(id);
                    if (state == null) {
                        callback.failure(404, "Unknown ELYX module: " + id);
                        return;
                    }
                    updateModuleConfig(id, state, config);
                    boolean enabledChanged = applyModuleEnabled(id, state, enabled);
                    if (message.has("x") && message.get("x").isJsonPrimitive()) {
                        state.x = message.get("x").getAsDouble();
                    }
                    if (message.has("y") && message.get("y").isJsonPrimitive()) {
                        state.y = message.get("y").getAsDouble();
                    }
                    if (message.has("scale") && message.get("scale").isJsonPrimitive()) {
                        state.scale = message.get("scale").getAsDouble();
                    }
                    if (message.has("visible") && message.get("visible").isJsonPrimitive()) {
                        state.visible = message.get("visible").getAsBoolean();
                    }
                    if (message.has("locked") && message.get("locked").isJsonPrimitive()) {
                        state.locked = message.get("locked").getAsBoolean();
                    }
                    clampPosition(state);
                    saveSettings();
                    if (enabledChanged) {
                        syncMainInterfaceState(id, state);
                    }
                    callback.success("ok");
                } catch (Exception error) {
                    callback.failure(500, error.getMessage() == null
                        ? error.getClass().getSimpleName() : error.getMessage());
                }
            }
        });
        return true;
    }

    private void scheduleClientAction(final String action, final CefQueryCallback callback) {
        minecraft.addScheduledTask(new Runnable() {
            @Override
            public void run() {
                try {
                    if ("closeInterface".equals(action)) {
                        minecraft.displayGuiScreen(null);
                    } else if ("openHudEditor".equals(action)) {
                        if (minecraft.theWorld == null || minecraft.thePlayer == null
                                || (minecraft.currentScreen instanceof ElyxBrowserScreen
                                    && ((ElyxBrowserScreen) minecraft.currentScreen).isMainMenu())) {
                            callback.failure(409, "HUD editor is only available in-game");
                            return;
                        }
                        minecraft.displayGuiScreen(new ElyxBrowserScreen("hud-editor.html"));
                    } else if ("openClickGui".equals(action)) {
                        minecraft.displayGuiScreen(new ElyxBrowserScreen());
                    } else if ("resetHudLayout".equals(action)) {
                        resetModulePositions();
                        for (ModuleState state : states.values()) {
                            if (state != null) {
                                state.scale = 1.0D;
                                state.locked = false;
                                clampPosition(state);
                            }
                        }
                        saveSettings();
                    } else if ("openSingleplayer".equals(action)) {
                        minecraft.displayGuiScreen(new GuiSelectWorld(minecraft.currentScreen));
                    } else if ("openMultiplayer".equals(action)) {
                        minecraft.displayGuiScreen(new GuiMultiplayer(minecraft.currentScreen));
                    } else if ("openOptions".equals(action)) {
                        minecraft.displayGuiScreen(new GuiOptions(minecraft.currentScreen,
                            minecraft.gameSettings));
                    } else if ("quitGame".equals(action)) {
                        minecraft.shutdown();
                    }
                    callback.success("ok");
                } catch (IOException error) {
                    LOG.error("[ELYX] Could not save HUD layout", error);
                    callback.failure(500, error.getMessage() == null
                        ? "Could not save HUD layout" : error.getMessage());
                } catch (RuntimeException error) {
                    callback.failure(500, error.getMessage() == null
                        ? error.getClass().getSimpleName() : error.getMessage());
                }
            }
        });
    }

    private Map<String, Object> moduleSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<String, Object>();
        for (String id : browserManager.getModuleIds()) {
            ModuleState state = states.get(id);
            if (state == null) {
                continue;
            }
            Map<String, Object> value = new LinkedHashMap<String, Object>();
            value.put("enabled", Boolean.valueOf(state.enabled));
            value.put("config", state.config);
            value.put("x", Double.valueOf(state.x));
            value.put("y", Double.valueOf(state.y));
            value.put("scale", Double.valueOf(state.scale));
            value.put("visible", Boolean.valueOf(state.visible));
            value.put("locked", Boolean.valueOf(state.locked));
            snapshot.put(id, value);
        }
        snapshot.put("_viewportWidth", Integer.valueOf(viewportWidth));
        snapshot.put("_viewportHeight", Integer.valueOf(viewportHeight));
        return snapshot;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseConfig(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        return GSON.fromJson(element, Map.class);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !initialized) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null) {
            restoreAllFeatures();
            return;
        }
        updateViewport(mc);
        handleFeatureKeys(mc);
        applyGameFeatures(mc);
        long now = System.currentTimeMillis();
        if (now - lastDataUpdate < DATA_UPDATE_INTERVAL_MS) {
            return;
        }
        lastDataUpdate = now;
        pruneClicks(now);
        for (Map.Entry<String, ModuleState> entry : states.entrySet()) {
            ModuleState state = entry.getValue();
            if (state.enabled) {
                if (state.browser == null) {
                    try {
                        ensureBrowser(entry.getKey(), state);
                    } catch (Exception error) {
                        LOG.error("[ELYX-Modules] Could not start module " + entry.getKey(), error);
                        state.enabled = false;
                        try {
                            saveSettings();
                        } catch (IOException saveError) {
                            LOG.error("[ELYX-Modules] Could not persist module failure", saveError);
                        }
                        continue;
                    }
                }
                updateModulePage(mc, entry.getKey(), state);
            }
        }
    }

    @SubscribeEvent
    public void onMouseInput(InputEvent.MouseInputEvent event) {
        if (minecraft == null || minecraft.currentScreen != null || minecraft.thePlayer == null) {
            return;
        }
        int button = Mouse.getEventButton();
        if (button == -1 || !Mouse.getEventButtonState()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (button == 0) {
            leftClicks.addLast(now);
        } else if (button == 1) {
            rightClicks.addLast(now);
        }
    }

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Text event) {
        if (!initialized || !overlaysVisible || minecraft.currentScreen != null) {
            return;
        }
        renderModules();
    }

    @SubscribeEvent
    public void onRenderOverlayPre(Pre event) {
        if (event.type == RenderGameOverlayEvent.ElementType.CROSSHAIRS
                && overlaysVisible && isEnabled("crosshair") && minecraft.currentScreen == null) {
            event.setCanceled(true);
        }
    }

    public void renderModules() {
        if (!initialized || !overlaysVisible) {
            return;
        }
        updateViewport(minecraft);
        for (Map.Entry<String, ModuleState> entry : states.entrySet()) {
            ModuleState state = entry.getValue();
            if (!state.enabled || state.browser == null) {
                continue;
            }
            if (!state.visible) {
                continue;
            }
            uploadFrame(state);
        }
        drawModuleTextures();
        drawCustomCrosshair();
    }

    private void updateViewport(Minecraft mc) {
        int displayWidth = Math.max(1, mc.displayWidth);
        int displayHeight = Math.max(1, mc.displayHeight);
        int guiScale = mc.gameSettings.guiScale;
        if (scaledResolution == null || scaledDisplayWidth != displayWidth
                || scaledDisplayHeight != displayHeight || scaledGuiScale != guiScale) {
            scaledResolution = new ScaledResolution(mc);
            scaledDisplayWidth = displayWidth;
            scaledDisplayHeight = displayHeight;
            scaledGuiScale = guiScale;
        }
        int newScale = scaledResolution.getScaleFactor();
        int newWidth = scaledResolution.getScaledWidth();
        int newHeight = scaledResolution.getScaledHeight();
        if (newWidth == viewportWidth && newHeight == viewportHeight && newScale == scaleFactor) {
            return;
        }
        viewportWidth = newWidth;
        viewportHeight = newHeight;
        scaleFactor = newScale;
        for (ModuleState state : states.values()) {
            if (state.browser != null) {
                state.browser.requestRepaint();
            }
            clampPosition(state);
        }
    }

    private void ensureBrowser(String id, ModuleState state) throws IOException {
        if (state.browser != null) {
            return;
        }
        updateViewport(minecraft);
        ElyxBrowserManager manager = browserManager;
        if (manager.getClient() == null) {
            try {
                manager.ensureStarted(minecraft, Math.max(1, minecraft.displayWidth),
                    Math.max(1, minecraft.displayHeight));
            } catch (Exception error) {
                throw new IOException("Could not start the JCEF client", error);
            }
        }
        File page = manager.getModulePage(id);
        CefClient client = manager.getClient();
        if (page == null || !page.isFile() || client == null) {
            throw new IOException("JCEF module page or client is unavailable for " + id);
        }
        assignDefaultPosition(id, state);
        state.url = page.toURI().toString();
        state.browser = ElyxOsrBrowser.create(client, state.url,
            MODULE_VIEW_WIDTH, MODULE_VIEW_HEIGHT);
        state.browser.setWindowVisibility(true);
        state.browser.setFocus(false);
    }

    private void assignDefaultPosition(String id, ModuleState state) {
        if (state.x >= 0.0D && state.y >= 0.0D) {
            clampPosition(state);
            return;
        }
        int columns = Math.max(1, Math.min(4, (viewportWidth - 16) / 180));
        int rows = Math.max(1, (viewportHeight - 16) / 80);
        int slots = columns * rows;
        for (int slot = 0; slot < slots; slot++) {
            double x = 8.0D + (slot % columns) * 180.0D;
            double y = 8.0D + (slot / columns) * 80.0D;
            boolean occupied = false;
            for (Map.Entry<String, ModuleState> entry : states.entrySet()) {
                ModuleState other = entry.getValue();
                if (!entry.getKey().equals(id) && other.enabled
                        && other.x >= 0.0D && other.y >= 0.0D
                        && Math.abs(other.x - x) < 160.0D
                        && Math.abs(other.y - y) < 72.0D) {
                    occupied = true;
                    break;
                }
            }
            if (!occupied) {
                state.x = x;
                state.y = y;
                clampPosition(state);
                return;
            }
        }
        int activeCount = 0;
        for (ModuleState other : states.values()) {
            if (other.enabled) {
                activeCount++;
            }
        }
        state.x = 8.0D + (activeCount % columns) * 180.0D;
        state.y = 8.0D + ((activeCount / columns) % rows) * 80.0D;
        clampPosition(state);
    }

    private void clampPosition(ModuleState state) {
        if (state.x >= 0.0D) {
            state.x = Math.min(state.x,
                Math.max(0, viewportWidth - (int) (240.0D * state.scale)));
        }
        if (state.y >= 0.0D) {
            state.y = Math.min(state.y,
                Math.max(0, viewportHeight - (int) (120.0D * state.scale)));
        }
        state.scale = Math.max(0.25D, Math.min(3.0D, state.scale));
    }

    private void closeBrowser(ModuleState state) {
        if (state.browser != null) {
            state.browser.close(true);
            state.browser = null;
        }
        if (state.texture != 0) {
            GlStateManager.deleteTexture(state.texture);
            state.texture = 0;
        }
        state.textureWidth = 0;
        state.textureHeight = 0;
        state.renderedSequence = 0L;
        state.lastUpdateScript = null;
    }

    private void updateModulePage(Minecraft mc, String id, ModuleState state) {
        if (state.browser == null || !state.browser.hasDocument()) {
            return;
        }
        Map<String, Object> payload = collectData(mc, id, state);
        String json = GSON.toJson(payload);
        String config = GSON.toJson(state.config);
        String script = "if(window.ELYXModule){var d=" + json + ";"
            + "var root=document.querySelector('#elyx-module,#module');"
            + "var statusNode=document.getElementById('elyx-unavailable');"
            + "if(d.enabled===false){if(!statusNode){statusNode=document.createElement('div');"
            + "statusNode.id='elyx-unavailable';statusNode.style.cssText='position:absolute;left:0;top:0;"
            + "padding:8px 10px;background:rgba(25,27,30,.9);border:1px solid #ffffff29;"
            + "border-radius:5px;color:#f1f1f1;font:11px Arial;max-width:260px;';"
            + "document.body.appendChild(statusNode);}statusNode.textContent=d.message||'Not implemented';"
            + "if(root)root.style.visibility='hidden';}else{if(statusNode&&statusNode.parentNode)"
            + "statusNode.parentNode.removeChild(statusNode);"
            + "if(root)root.style.visibility='';}"
            + "window.ELYXModule.setVisible(true);"
            + "window.ELYXModule.setPosition(0,0);window.ELYXModule.setScale(1);"
            + "if(typeof window.ELYXModule.setConfig==='function')"
            + "window.ELYXModule.setConfig(" + config + ");"
            + "window.ELYXModule.update(d);}";
        if (script.equals(state.lastUpdateScript)) {
            return;
        }
        state.lastUpdateScript = script;
        state.browser.executeJavaScript(script, state.url, 0);
    }

    private Map<String, Object> collectData(Minecraft mc, String id, ModuleState state) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("visible", true);
        data.put("enabled", isImplemented(id));
        if (!isImplemented(id)) {
            data.put("message", "Forge behavior is not implemented for this module.");
        }
        EntityPlayerSP player = mc.thePlayer;
        if (player == null) {
            return data;
        }
        if ("keystrokes".equals(id) || "keystrokes-hud".equals(id)) {
            Map<String, Boolean> keys = new LinkedHashMap<String, Boolean>();
            keys.put("W", Boolean.valueOf(mc.gameSettings.keyBindForward.isKeyDown()));
            keys.put("A", Boolean.valueOf(mc.gameSettings.keyBindLeft.isKeyDown()));
            keys.put("S", Boolean.valueOf(mc.gameSettings.keyBindBack.isKeyDown()));
            keys.put("D", Boolean.valueOf(mc.gameSettings.keyBindRight.isKeyDown()));
            keys.put("SPACE", Boolean.valueOf(mc.gameSettings.keyBindJump.isKeyDown()));
            data.put("keys", keys);
        } else if ("fps".equals(id)) {
            data.put("fps", Integer.valueOf(Minecraft.getDebugFPS()));
        } else if ("cps".equals(id) || "cps-display".equals(id)) {
            data.put("left", Integer.valueOf(leftClicks.size()));
            data.put("right", Integer.valueOf(rightClicks.size()));
        } else if ("coordinates".equals(id) || "coordinates-hud".equals(id)) {
            data.put("x", Double.valueOf(player.posX));
            data.put("y", Double.valueOf(player.posY));
            data.put("z", Double.valueOf(player.posZ));
        } else if ("direction".equals(id) || "direction-hud".equals(id)
                || "compass".equals(id)) {
            data.put("direction", direction(player.rotationYaw));
            data.put("degrees", Float.valueOf(player.rotationYaw));
        } else if ("ping".equals(id)) {
            data.put("ms", Integer.valueOf(getPing(mc)));
            data.put("server", serverAddress(mc));
        } else if ("clock".equals(id)) {
            data.put("time", CLOCK_FORMAT.format(new Date()));
        } else if ("memory".equals(id)) {
            Runtime runtime = Runtime.getRuntime();
            data.put("used", formatBytes(runtime.totalMemory() - runtime.freeMemory()));
            data.put("total", formatBytes(runtime.maxMemory()));
        } else if ("playtime".equals(id) || "stopwatch".equals(id)) {
            data.put("time", formatDuration((System.currentTimeMillis() - startedAt) / 1000L));
        } else if ("armor-status".equals(id) || "item-durability".equals(id)) {
            data.put("items", armorItems(player));
        } else if ("potion-effects".equals(id) || "potion-hud".equals(id)
                || "player-effects".equals(id)) {
            data.put("effects", potionEffects(player));
        } else if ("server-info".equals(id)) {
            data.put("address", serverAddress(mc));
            data.put("players", Integer.valueOf(playerCount(mc)));
        } else if ("scoreboard".equals(id)) {
            addScoreboardData(mc, data);
        } else if ("tab-list".equals(id) || "tab-editor".equals(id)) {
            data.put("players", tabPlayers(mc, state));
        } else if ("boss-bar".equals(id)) {
            if (BossStatus.bossName != null && BossStatus.statusBarTime > 0) {
                data.put("name", BossStatus.bossName);
                data.put("progress", Float.valueOf(BossStatus.healthScale * 100.0F));
            } else {
                data.put("name", "No active boss");
                data.put("progress", Float.valueOf(0.0F));
            }
        } else if ("item-counter".equals(id)) {
            ItemStack held = player.getHeldItem();
            data.put("count", Integer.valueOf(held == null ? 0 : held.stackSize));
            data.put("item", held == null ? "Empty hand" : held.getDisplayName());
        } else if ("toggle-sprint".equals(id)) {
            data.put("active", Boolean.valueOf(player.isSprinting()));
        } else if ("toggle-sneak".equals(id)) {
            data.put("active", Boolean.valueOf(player.isSneaking()));
        } else if ("waypoints".equals(id)) {
            List<Map<String, Object>> waypoints = waypointData(player, state);
            data.put("items", waypoints);
            data.put("value", waypoints.size() + " saved");
        } else if ("zoom".equals(id) || "fov-changer".equals(id) || "fullbright".equals(id)
                || "crosshair".equals(id) || "screenshot".equals(id)) {
            data.put("active", Boolean.TRUE);
            if ("zoom".equals(id)) {
                data.put("active", Boolean.valueOf(ZOOM_KEY.isKeyDown()));
            } else if ("fov-changer".equals(id)) {
                data.put("value", Math.round(mc.gameSettings.fovSetting) + " FOV");
            } else if ("fullbright".equals(id)) {
                data.put("value", Math.round(mc.gameSettings.gammaSetting) + " gamma");
            } else if ("screenshot".equals(id)) {
                data.put("value", "Press F9 to capture");
            }
        } else if ("fps-limiter".equals(id) || "particles".equals(id)
                || "low-graphics".equals(id)) {
            data.put("active", Boolean.TRUE);
            if ("fps-limiter".equals(id)) {
                data.put("value", mc.gameSettings.limitFramerate + " FPS");
            } else if ("particles".equals(id)) {
                String[] particleLevels = {"All", "Decreased", "Minimal"};
                int setting = Math.max(0, Math.min(2, mc.gameSettings.particleSetting));
                data.put("value", particleLevels[setting] + " particles");
            } else {
                data.put("value", mc.gameSettings.renderDistanceChunks + " chunks");
            }
        } else if ("target-hud".equals(id) || "reach-display".equals(id)
                || "block-info".equals(id)) {
            addTargetData(mc, player, id, data);
        } else if (!isImplemented(id)) {
            data.put("enabled", Boolean.FALSE);
            data.put("message", "No live Forge implementation is available for this module.");
        }
        data.put("config", state.config);
        return data;
    }

    private static boolean isImplemented(String id) {
        return "keystrokes".equals(id) || "keystrokes-hud".equals(id)
            || "fps".equals(id) || "cps".equals(id) || "cps-display".equals(id)
            || "coordinates".equals(id) || "coordinates-hud".equals(id)
            || "direction".equals(id) || "direction-hud".equals(id) || "compass".equals(id)
            || "ping".equals(id) || "clock".equals(id) || "memory".equals(id)
            || "playtime".equals(id) || "stopwatch".equals(id)
            || "armor-status".equals(id) || "item-durability".equals(id)
            || "potion-effects".equals(id) || "potion-hud".equals(id)
            || "player-effects".equals(id) || "server-info".equals(id)
            || "item-counter".equals(id) || "toggle-sprint".equals(id)
            || "toggle-sneak".equals(id) || "target-hud".equals(id)
            || "reach-display".equals(id) || "block-info".equals(id)
            || "scoreboard".equals(id) || "tab-list".equals(id)
            || "tab-editor".equals(id) || "boss-bar".equals(id)
            || "crosshair".equals(id) || "waypoints".equals(id)
            || "screenshot".equals(id) || "zoom".equals(id)
            || "fullbright".equals(id) || "fov-changer".equals(id)
            || "fps-limiter".equals(id) || "particles".equals(id)
            || "low-graphics".equals(id);
    }

    private static String direction(float yaw) {
        String[] directions = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
        int index = Math.floorMod(Math.round(yaw / 45.0F), directions.length);
        return directions[index];
    }

    private static int getPing(Minecraft mc) {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return -1;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        return info == null ? -1 : info.getResponseTime();
    }

    private static String serverAddress(Minecraft mc) {
        if (mc.getCurrentServerData() == null) {
            return mc.isIntegratedServerRunning() ? "Singleplayer" : "Not connected";
        }
        return mc.getCurrentServerData().serverIP;
    }

    private static int playerCount(Minecraft mc) {
        if (mc.getNetHandler() == null) {
            return mc.thePlayer == null ? 0 : 1;
        }
        Collection<NetworkPlayerInfo> players = mc.getNetHandler().getPlayerInfoMap();
        return players == null ? 0 : players.size();
    }

    private static void addScoreboardData(Minecraft mc, Map<String, Object> data) {
        Scoreboard scoreboard = mc.theWorld.getScoreboard();
        ScoreObjective objective = scoreboard.getObjectiveInDisplaySlot(1);
        List<String> lines = new ArrayList<String>();
        if (objective != null) {
            List<Score> scores = new ArrayList<Score>(scoreboard.getSortedScores(objective));
            Collections.reverse(scores);
            for (Score score : scores) {
                if (score.getPlayerName().startsWith("#")) {
                    continue;
                }
                String playerName = ScorePlayerTeam.formatPlayerName(
                    scoreboard.getPlayersTeam(score.getPlayerName()), score.getPlayerName());
                lines.add(playerName + " " + score.getScorePoints());
                if (lines.size() == 15) {
                    break;
                }
            }
            data.put("title", objective.getDisplayName());
        } else {
            data.put("title", "No scoreboard");
        }
        data.put("lines", lines);
    }

    private static List<Map<String, Object>> tabPlayers(Minecraft mc, ModuleState state) {
        List<Map<String, Object>> players = new ArrayList<Map<String, Object>>();
        if (mc.getNetHandler() == null) {
            return players;
        }
        boolean showPing = !Boolean.FALSE.equals(state.config.get("setting0"));
        for (NetworkPlayerInfo info : mc.getNetHandler().getPlayerInfoMap()) {
            Map<String, Object> player = new LinkedHashMap<String, Object>();
            String name = info.getGameProfile().getName();
            if (showPing && info.getResponseTime() >= 0) {
                name += "  " + info.getResponseTime() + " ms";
            }
            player.put("name", name);
            player.put("ping", Integer.valueOf(info.getResponseTime()));
            players.add(player);
        }
        return players;
    }

    private static List<Map<String, Object>> armorItems(EntityPlayerSP player) {
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        for (int slot = 0; slot < 4; slot++) {
            addDurabilityItem(items, player.getCurrentArmor(slot));
        }
        addDurabilityItem(items, player.getHeldItem());
        return items;
    }

    private static void addDurabilityItem(List<Map<String, Object>> items, ItemStack stack) {
        if (stack == null || stack.getMaxDamage() <= 0) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        item.put("name", stack.getDisplayName());
        item.put("durability", Integer.valueOf(Math.max(0,
            (stack.getMaxDamage() - stack.getItemDamage()) * 100 / stack.getMaxDamage())));
        items.add(item);
    }

    private static List<Map<String, Object>> potionEffects(EntityPlayerSP player) {
        List<Map<String, Object>> effects = new ArrayList<Map<String, Object>>();
        for (Object value : player.getActivePotionEffects()) {
            PotionEffect effect = (PotionEffect) value;
            Potion potion = Potion.potionTypes[effect.getPotionID()];
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("name", potion == null ? "Effect " + effect.getPotionID() : potion.getName());
            item.put("duration", formatDuration(effect.getDuration() / 20));
            effects.add(item);
        }
        return effects;
    }

    private static void addTargetData(Minecraft mc, EntityPlayerSP player, String id,
            Map<String, Object> data) {
        MovingObjectPosition hit = mc.objectMouseOver;
        if (hit == null) {
            data.put("name", "No target");
            data.put("blocks", Double.valueOf(0.0D));
            data.put("health", Float.valueOf(0.0F));
            data.put("maxHealth", Float.valueOf(1.0F));
            return;
        }
        double distance = player.getDistance(hit.hitVec.xCoord, hit.hitVec.yCoord, hit.hitVec.zCoord);
        data.put("blocks", Double.valueOf(Math.round(distance * 100.0D) / 100.0D));
        if (hit.entityHit != null) {
            data.put("name", hit.entityHit.getName());
            if (hit.entityHit instanceof net.minecraft.entity.EntityLivingBase) {
                net.minecraft.entity.EntityLivingBase target =
                    (net.minecraft.entity.EntityLivingBase) hit.entityHit;
                data.put("health", Float.valueOf(target.getHealth()));
                data.put("maxHealth", Float.valueOf(target.getMaxHealth()));
            }
        } else {
            if (id.equals("block-info") && hit.getBlockPos() != null
                    && mc.theWorld != null) {
                data.put("name", mc.theWorld.getBlockState(hit.getBlockPos())
                    .getBlock().getLocalizedName());
            } else {
                data.put("name", "Block");
            }
        }
    }

    private static String formatBytes(long bytes) {
        return String.format(Locale.ROOT, "%.0f MB",
            Double.valueOf(bytes / (1024.0D * 1024.0D)));
    }

    private static String formatDuration(long seconds) {
        long safeSeconds = Math.max(0L, seconds);
        long hours = safeSeconds / 3600L;
        long minutes = (safeSeconds / 60L) % 60L;
        long remainder = safeSeconds % 60L;
        return hours > 0
            ? String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, remainder)
            : String.format(Locale.ROOT, "%02d:%02d", minutes, remainder);
    }

    private void pruneClicks(long now) {
        while (!leftClicks.isEmpty() && now - leftClicks.peekFirst().longValue() > CPS_WINDOW_MS) {
            leftClicks.removeFirst();
        }
        while (!rightClicks.isEmpty() && now - rightClicks.peekFirst().longValue() > CPS_WINDOW_MS) {
            rightClicks.removeFirst();
        }
    }

    private void uploadFrame(ModuleState state) {
        int[] meta = uploadMeta;
        long sequence = state.browser.prepareFrame(state.renderedSequence, meta);
        if (sequence == 0L) {
            return;
        }
        state.renderedSequence = sequence;
        if (meta[4] <= 0 || meta[5] <= 0) {
            return;
        }
        if (state.texture == 0) {
            state.texture = GL11.glGenTextures();
        }
        boolean recreate = meta[0] != state.textureWidth
            || meta[1] != state.textureHeight;
        ElyxBrowserScreen.uploadTexture(state.texture, state.browser.getUploadBuffer(),
            meta[0], meta[1], meta[2], meta[3], meta[4], meta[5], recreate);
        state.textureWidth = meta[0];
        state.textureHeight = meta[1];
    }

    private void drawModuleTextures() {
        GlStateManager.pushMatrix();
        GlStateManager.disableDepth();
        GlStateManager.disableLighting();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlStateManager.disableAlpha();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.enableTexture2D();
        for (ModuleState state : states.values()) {
            if (!state.enabled || !state.visible || state.texture == 0 || state.textureWidth == 0
                    || state.textureHeight == 0) {
                continue;
            }
            GlStateManager.bindTexture(state.texture);
            ElyxBrowserScreen.drawTexturedRect((float) state.x, (float) state.y,
                (float) (state.textureWidth * state.scale),
                (float) (state.textureHeight * state.scale), 0.0F, 0.0F, 1.0F, 1.0F);
        }
        GlStateManager.bindTexture(0);
        GlStateManager.disableBlend();
        GlStateManager.enableAlpha();
        GlStateManager.enableDepth();
        GlStateManager.enableLighting();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.popMatrix();
    }

    private void applyGameFeatures(Minecraft mc) {
        EntityPlayerSP player = mc.thePlayer;
        ModuleState sprint = states.get("toggle-sprint");
        ModuleState sneak = states.get("toggle-sneak");
        if (sprint != null && sprint.enabled) {
            player.setSprinting(sprintLatched && mc.gameSettings.keyBindForward.isKeyDown()
                && !mc.gameSettings.keyBindSneak.isKeyDown());
        }
        if (sneak != null && sneak.enabled) {
            player.setSneaking(sneakLatched || mc.gameSettings.keyBindSneak.isKeyDown());
        }
        applyFullbright(mc);
        applyZoom(mc);
        applyPerformanceFeatures(mc);
    }

    private void handleFeatureKeys(Minecraft mc) {
        if (mc.currentScreen != null) {
            return;
        }
        if (isEnabled("toggle-sprint")) {
            while (SPRINT_TOGGLE_KEY.isPressed()) {
                sprintLatched = !sprintLatched;
            }
        } else {
            sprintLatched = false;
        }
        if (isEnabled("toggle-sneak")) {
            while (SNEAK_TOGGLE_KEY.isPressed()) {
                sneakLatched = !sneakLatched;
            }
        } else {
            sneakLatched = false;
        }
        if (isEnabled("waypoints")) {
            while (WAYPOINT_KEY.isPressed()) {
                addWaypoint(mc.thePlayer, states.get("waypoints"));
            }
        }
        if (isEnabled("screenshot")) {
            while (SCREENSHOT_KEY.isPressed()) {
                mc.ingameGUI.getChatGUI().printChatMessage(ScreenShotHelper.saveScreenshot(
                    mc.mcDataDir, mc.displayWidth, mc.displayHeight, mc.getFramebuffer()));
            }
        }
    }

    private void applyFullbright(Minecraft mc) {
        ModuleState state = states.get("fullbright");
        if (state != null && state.enabled) {
            if (originalGamma == null) {
                originalGamma = Float.valueOf(mc.gameSettings.gammaSetting);
            }
            mc.gameSettings.gammaSetting = (float) Math.max(0.0D,
                Math.min(100.0D, configNumber(state, "setting0", 100.0D)));
        } else if (originalGamma != null) {
            mc.gameSettings.gammaSetting = originalGamma.floatValue();
            originalGamma = null;
        }
    }

    private void applyZoom(Minecraft mc) {
        ModuleState zoom = states.get("zoom");
        ModuleState fov = states.get("fov-changer");
        boolean zooming = zoom != null && zoom.enabled && ZOOM_KEY.isKeyDown();
        boolean changingFov = fov != null && fov.enabled;
        if (zooming || changingFov) {
            if (originalFov == null) {
                originalFov = Float.valueOf(mc.gameSettings.fovSetting);
            }
            double configured = zooming
                ? configNumber(zoom, "setting0", 50.0D)
                : 30.0D + configNumber(fov, "setting0", 50.0D) * 0.8D;
            mc.gameSettings.fovSetting = (float) Math.max(10.0D, Math.min(110.0D, configured));
        } else if (originalFov != null) {
            mc.gameSettings.fovSetting = originalFov.floatValue();
            originalFov = null;
        }
    }

    private void applyPerformanceFeatures(Minecraft mc) {
        ModuleState limiter = states.get("fps-limiter");
        if (limiter != null && limiter.enabled) {
            if (originalFpsLimit == null) {
                originalFpsLimit = Integer.valueOf(mc.gameSettings.limitFramerate);
            }
            int limit = (int) configNumber(limiter, "setting0", 144.0D);
            mc.gameSettings.limitFramerate = Math.max(30, Math.min(300, limit));
        } else if (originalFpsLimit != null) {
            mc.gameSettings.limitFramerate = originalFpsLimit.intValue();
            originalFpsLimit = null;
        }

        ModuleState particles = states.get("particles");
        boolean particleControl = particles != null && particles.enabled;
        if (particleControl) {
            if (originalParticleSetting == null) {
                originalParticleSetting = Integer.valueOf(mc.gameSettings.particleSetting);
            }
            int amount = (int) configNumber(particles, "setting0", 100.0D);
            mc.gameSettings.particleSetting = amount >= 67 ? 0 : amount >= 34 ? 1 : 2;
        } else if (originalParticleSetting != null) {
            mc.gameSettings.particleSetting = originalParticleSetting.intValue();
            originalParticleSetting = null;
        }

        ModuleState lowGraphics = states.get("low-graphics");
        if (lowGraphics != null && lowGraphics.enabled) {
            if (originalRenderDistance == null) {
                originalRenderDistance =
                    Integer.valueOf(mc.gameSettings.renderDistanceChunks);
            }
            int chunks = (int) configNumber(lowGraphics, "setting0", 6.0D);
            mc.gameSettings.renderDistanceChunks =
                Math.max(2, Math.min(16, chunks));
        } else if (originalRenderDistance != null) {
            mc.gameSettings.renderDistanceChunks =
                originalRenderDistance.intValue();
            originalRenderDistance = null;
        }
    }

    private static double configNumber(ModuleState state, String key, double fallback) {
        Object value = state.config.get(key);
        return value instanceof Number ? ((Number) value).doubleValue() : fallback;
    }

    private void restoreFeatureIfNeeded(String id) {
        if ("fullbright".equals(id) && originalGamma != null && minecraft != null) {
            minecraft.gameSettings.gammaSetting = originalGamma.floatValue();
            originalGamma = null;
        }
        if (("zoom".equals(id) || "fov-changer".equals(id))
                && !isEnabled("zoom") && !isEnabled("fov-changer")
                && originalFov != null && minecraft != null) {
            minecraft.gameSettings.fovSetting = originalFov.floatValue();
            originalFov = null;
        }
        if ("toggle-sprint".equals(id) && minecraft != null && minecraft.thePlayer != null) {
            sprintLatched = false;
            minecraft.thePlayer.setSprinting(false);
        }
        if ("toggle-sneak".equals(id) && minecraft != null && minecraft.thePlayer != null) {
            sneakLatched = false;
            minecraft.thePlayer.setSneaking(false);
        }
    }

    private void restoreAllFeatures() {
        if (minecraft == null) {
            return;
        }
        if (originalGamma != null) {
            minecraft.gameSettings.gammaSetting = originalGamma.floatValue();
            originalGamma = null;
        }
        if (originalFov != null) {
            minecraft.gameSettings.fovSetting = originalFov.floatValue();
            originalFov = null;
        }
        if (originalFpsLimit != null) {
            minecraft.gameSettings.limitFramerate = originalFpsLimit.intValue();
            originalFpsLimit = null;
        }
        if (originalParticleSetting != null) {
            minecraft.gameSettings.particleSetting = originalParticleSetting.intValue();
            originalParticleSetting = null;
        }
        if (originalRenderDistance != null) {
            minecraft.gameSettings.renderDistanceChunks =
                originalRenderDistance.intValue();
            originalRenderDistance = null;
        }
        if (minecraft.thePlayer != null) {
            if (!isEnabled("toggle-sprint")) {
                minecraft.thePlayer.setSprinting(false);
            }
            if (!isEnabled("toggle-sneak")) {
                minecraft.thePlayer.setSneaking(false);
            }
        }
    }

    private void drawCustomCrosshair() {
        if (!isEnabled("crosshair") || minecraft.currentScreen != null) {
            return;
        }
        ModuleState state = states.get("crosshair");
        int size = 4 + (int) (configNumber(state, "setting0", 50.0D) / 4.0D);
        int thickness = 1 + (int) (configNumber(state, "setting1", 50.0D) / 25.0D);
        int gap = (int) (configNumber(state, "setting2", 50.0D) / 10.0D);
        int centerX = viewportWidth / 2;
        int centerY = viewportHeight / 2;
        int color = 0xFFE8C94B;
        drawRect(centerX - size, centerY - thickness / 2,
            centerX - gap, centerY + (thickness + 1) / 2, color);
        drawRect(centerX + gap, centerY - thickness / 2,
            centerX + size, centerY + (thickness + 1) / 2, color);
        drawRect(centerX - thickness / 2, centerY - size,
            centerX + (thickness + 1) / 2, centerY - gap, color);
        drawRect(centerX - thickness / 2, centerY + gap,
            centerX + (thickness + 1) / 2, centerY + size, color);
    }

    private void addWaypoint(EntityPlayerSP player, ModuleState state) {
        if (player == null || state == null) {
            return;
        }
        List<Map<String, Object>> waypoints = getWaypoints(state);
        Map<String, Object> waypoint = new LinkedHashMap<String, Object>();
        waypoint.put("name", "Waypoint " + (waypoints.size() + 1));
        waypoint.put("x", Double.valueOf(player.posX));
        waypoint.put("y", Double.valueOf(player.posY));
        waypoint.put("z", Double.valueOf(player.posZ));
        waypoints.add(waypoint);
        try {
            saveSettings();
        } catch (IOException error) {
            LOG.error("[ELYX-Modules] Could not save waypoint", error);
        }
    }

    private static List<Map<String, Object>> waypointData(EntityPlayerSP player, ModuleState state) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> waypoint : getWaypoints(state)) {
            Map<String, Object> item = new LinkedHashMap<String, Object>(waypoint);
            double dx = player.posX - numeric(waypoint.get("x"));
            double dy = player.posY - numeric(waypoint.get("y"));
            double dz = player.posZ - numeric(waypoint.get("z"));
            item.put("distance", Double.valueOf(Math.sqrt(dx * dx + dy * dy + dz * dz)));
            result.add(item);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> getWaypoints(ModuleState state) {
        Object value = state.config.get("waypoints");
        if (value instanceof List<?>) {
            return (List<Map<String, Object>>) value;
        }
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        state.config.put("waypoints", result);
        return result;
    }

    private static double numeric(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : 0.0D;
    }

    private static void drawRect(int left, int top, int right, int bottom, int color) {
        net.minecraft.client.gui.Gui.drawRect(left, top, right, bottom, color);
    }

    private void saveSettings() throws IOException {
        Files.write(settingsFile.toPath(), GSON.toJson(states).getBytes(StandardCharsets.UTF_8));
    }

    private void saveProfiles() throws IOException {
        if (profilesFile == null) {
            return;
        }
        Files.write(profilesFile.toPath(),
            GSON.toJson(profiles).getBytes(StandardCharsets.UTF_8));
    }

    public void setModulePosition(String id, double x, double y) throws IOException {
        updateModulePosition(id, x, y);
        saveSettings();
    }

    public void updateModulePosition(String id, double x, double y) {
        ModuleState state = requireState(id);
        state.x = x;
        state.y = y;
        clampPosition(state);
    }

    public void setModuleScale(String id, double scale) throws IOException {
        updateModuleScale(id, scale);
        saveSettings();
    }

    public void updateModuleScale(String id, double scale) {
        ModuleState state = requireState(id);
        state.scale = Math.max(0.25D, Math.min(3.0D, scale));
        clampPosition(state);
    }

    public double getModuleScale(String id) {
        return requireState(id).scale;
    }

    public double getModuleX(String id) {
        return requireState(id).x;
    }

    public double getModuleY(String id) {
        return requireState(id).y;
    }

    public boolean isModuleVisible(String id) {
        return requireState(id).visible;
    }

    public void setModuleVisible(String id, boolean visible) throws IOException {
        requireState(id).visible = visible;
        saveSettings();
    }

    public boolean isModuleLocked(String id) {
        return requireState(id).locked;
    }

    public void setModuleLocked(String id, boolean locked) throws IOException {
        requireState(id).locked = locked;
        saveSettings();
    }

    public void resetModuleScale(String id) throws IOException {
        requireState(id).scale = 1.0D;
        clampPosition(requireState(id));
        saveSettings();
    }

    public String findModuleAt(double x, double y) {
        String[] ids = browserManager.getModuleIds();
        for (int i = ids.length - 1; i >= 0; i--) {
            ModuleState state = states.get(ids[i]);
            if (state != null && state.enabled
                    && state.visible
                    && x >= state.x && y >= state.y
                    && x <= state.x + 240.0D * state.scale
                    && y <= state.y + 120.0D * state.scale) {
                return ids[i];
            }
        }
        return null;
    }

    public List<String> getEnabledModuleIds() {
        List<String> enabled = new ArrayList<String>();
        for (String id : browserManager.getModuleIds()) {
            if (isEnabled(id)) {
                enabled.add(id);
            }
        }
        return enabled;
    }

    public List<String> getAllModuleIds() {
        List<String> ids = allModuleIds;
        if (ids == null) {
            List<String> list = new ArrayList<String>();
            for (String id : browserManager.getModuleIds()) {
                list.add(id);
            }
            ids = Collections.unmodifiableList(list);
            allModuleIds = ids;
        }
        return ids;
    }

    public void toggleModule(String id) {
        ModuleState state = requireState(id);
        try {
            setModule(id, !state.enabled, state.config);
        } catch (IOException error) {
            LOG.error("[ELYX-Modules] Could not toggle module " + id, error);
        }
    }

    public void resetModulePositions() {
        for (String id : browserManager.getModuleIds()) {
            ModuleState state = states.get(id);
            if (state == null) {
                continue;
            }
            state.x = -1.0D;
            state.y = -1.0D;
            if (state.enabled) {
                assignDefaultPosition(id, state);
            }
        }
        try {
            saveSettings();
        } catch (IOException error) {
            LOG.error("[ELYX-Modules] Could not reset module positions", error);
        }
    }

    public void saveChanges() throws IOException {
        saveSettings();
    }

    private ModuleState requireState(String id) {
        ModuleState state = states.get(id);
        if (state == null) {
            throw new IllegalArgumentException("Unknown ELYX module: " + id);
        }
        return state;
    }
}
