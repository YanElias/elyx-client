package com.elyx.client;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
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
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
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
    private static final long DATA_UPDATE_INTERVAL_MS = 200L;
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

    private static final class ModuleState {
        boolean enabled;
        double x = -1.0D;
        double y = -1.0D;
        double scale = 1.0D;
        Map<String, Object> config = new LinkedHashMap<String, Object>();

        transient ElyxOsrBrowser browser;
        transient String url;
        transient int texture;
        transient int textureWidth;
        transient int textureHeight;
        transient long renderedSequence;
    }

    private final Map<String, ModuleState> states = new LinkedHashMap<String, ModuleState>();
    private final Deque<Long> leftClicks = new ArrayDeque<Long>();
    private final Deque<Long> rightClicks = new ArrayDeque<Long>();
    private final ElyxBrowserManager browserManager = ElyxBrowserManager.get();

    private Minecraft minecraft;
    private File settingsFile;
    private long startedAt;
    private long lastDataUpdate;
    private int scaleFactor = 1;
    private int viewportWidth = 1;
    private int viewportHeight = 1;
    private boolean initialized;
    private boolean keyBindingsRegistered;
    private boolean overlaysVisible = true;
    private boolean sprintLatched;
    private boolean sneakLatched;
    private Float originalGamma;
    private Float originalFov;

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
        if (config != null) {
            Object waypoints = state.config.get("waypoints");
            state.config = new LinkedHashMap<String, Object>(config);
            if ("waypoints".equals(id) && !state.config.containsKey("waypoints")
                    && waypoints != null) {
                state.config.put("waypoints", waypoints);
            }
        }
        if (state.enabled == enabled) {
            if (enabled) {
                ensureBrowser(id, state);
            }
            saveSettings();
            return;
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
        saveSettings();
    }

    @Override
    public boolean onQuery(CefBrowser browser, String request, CefQueryCallback callback) {
        JsonObject message;
        try {
            JsonElement parsed = new JsonParser().parse(request);
            if (!parsed.isJsonObject()) {
                callback.failure(400, "Expected a JSON object");
                return true;
            }
            message = parsed.getAsJsonObject();
        } catch (JsonSyntaxException error) {
            callback.failure(400, "Invalid bridge request JSON");
            return true;
        }
        if (!message.has("action") || !message.get("action").isJsonPrimitive()
                || !message.get("action").getAsJsonPrimitive().isString()
                || !"module".equals(message.get("action").getAsString())
                || !message.has("id") || !message.get("id").isJsonPrimitive()
                || !message.get("id").getAsJsonPrimitive().isString()
                || !message.has("enabled") || !message.get("enabled").isJsonPrimitive()
                || !message.get("enabled").getAsJsonPrimitive().isBoolean()
                || (message.has("config") && !message.get("config").isJsonObject())) {
            callback.failure(400, "Unsupported or incomplete ELYX bridge request");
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
                    setModule(id, enabled, config);
                    callback.success("ok");
                } catch (Exception error) {
                    callback.failure(500, error.getMessage() == null
                        ? error.getClass().getSimpleName() : error.getMessage());
                }
            }
        });
        return true;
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
            uploadFrame(state);
        }
        drawModuleTextures();
        drawCustomCrosshair();
    }

    private void updateViewport(Minecraft mc) {
        ScaledResolution resolution = new ScaledResolution(mc);
        int newScale = resolution.getScaleFactor();
        int newWidth = resolution.getScaledWidth();
        int newHeight = resolution.getScaledHeight();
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
        String[] ids = browserManager.getModuleIds();
        int index = 0;
        for (; index < ids.length; index++) {
            if (ids[index].equals(id)) {
                break;
            }
        }
        state.x = 8.0D + (index % 4) * 112.0D;
        state.y = 8.0D + ((index / 4) % 5) * 44.0D;
        clampPosition(state);
    }

    private void clampPosition(ModuleState state) {
        if (state.x >= 0.0D) {
            state.x = Math.min(state.x, Math.max(0, viewportWidth - 80));
        }
        if (state.y >= 0.0D) {
            state.y = Math.min(state.y, Math.max(0, viewportHeight - 40));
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
            + "var status=document.getElementById('elyx-unavailable');"
            + "if(d.enabled===false){if(!status){status=document.createElement('div');"
            + "status.id='elyx-unavailable';status.style.cssText='position:absolute;left:0;top:0;"
            + "padding:8px 10px;background:rgba(25,27,30,.9);border:1px solid #ffffff29;"
            + "border-radius:5px;color:#f1f1f1;font:11px Arial;max-width:260px;';"
            + "document.body.appendChild(status);}status.textContent=d.message||'Not implemented';"
            + "if(root)root.style.visibility='hidden';}else{if(status)status.remove();"
            + "if(root)root.style.visibility='';}"
            + "window.ELYXModule.setVisible(true);"
            + "window.ELYXModule.setPosition(0,0);window.ELYXModule.setScale(1);"
            + "window.ELYXModule.setConfig(" + config + ");"
            + "window.ELYXModule.update(d);}";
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
            keys.put("W", Boolean.valueOf(Keyboard.isKeyDown(Keyboard.KEY_W)));
            keys.put("A", Boolean.valueOf(Keyboard.isKeyDown(Keyboard.KEY_A)));
            keys.put("S", Boolean.valueOf(Keyboard.isKeyDown(Keyboard.KEY_S)));
            keys.put("D", Boolean.valueOf(Keyboard.isKeyDown(Keyboard.KEY_D)));
            keys.put("SPACE", Boolean.valueOf(Keyboard.isKeyDown(Keyboard.KEY_SPACE)));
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
            data.put("time", new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()));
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
        } else if ("zoom".equals(id) || "fullbright".equals(id)
                || "crosshair".equals(id) || "screenshot".equals(id)) {
            data.put("active", Boolean.TRUE);
            if ("zoom".equals(id)) {
                data.put("active", Boolean.valueOf(ZOOM_KEY.isKeyDown()));
            } else if ("screenshot".equals(id)) {
                data.put("value", "Press F9 to capture");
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
            || "crosshair".equals(id) || "waypoints".equals(id)
            || "screenshot".equals(id) || "zoom".equals(id)
            || "fullbright".equals(id);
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
        int[] dimensions = new int[2];
        long sequence = state.browser.prepareFrame(state.renderedSequence, dimensions);
        if (sequence == 0L) {
            return;
        }
        state.renderedSequence = sequence;
        if (state.texture == 0) {
            state.texture = GL11.glGenTextures();
        }
        boolean recreate = dimensions[0] != state.textureWidth
            || dimensions[1] != state.textureHeight;
        ElyxBrowserScreen.uploadTexture(state.texture, state.browser.getUploadBuffer(),
            dimensions[0], dimensions[1], recreate);
        state.textureWidth = dimensions[0];
        state.textureHeight = dimensions[1];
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
            if (!state.enabled || state.texture == 0 || state.textureWidth == 0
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
        ModuleState state = states.get("zoom");
        boolean zooming = state != null && state.enabled
            && ZOOM_KEY.isKeyDown();
        if (zooming) {
            if (originalFov == null) {
                originalFov = Float.valueOf(mc.gameSettings.fovSetting);
            }
            double configured = configNumber(state, "setting0", 50.0D);
            float zoomFov = (float) Math.max(10.0D, Math.min(70.0D, configured));
            mc.gameSettings.fovSetting = zoomFov;
        } else if (originalFov != null) {
            mc.gameSettings.fovSetting = originalFov.floatValue();
            originalFov = null;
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
        if ("zoom".equals(id) && originalFov != null && minecraft != null) {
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
        ScaledResolution resolution = new ScaledResolution(minecraft);
        int centerX = resolution.getScaledWidth() / 2;
        int centerY = resolution.getScaledHeight() / 2;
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

    public String findModuleAt(double x, double y) {
        String[] ids = browserManager.getModuleIds();
        for (int i = ids.length - 1; i >= 0; i--) {
            ModuleState state = states.get(ids[i]);
            if (state != null && state.enabled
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
