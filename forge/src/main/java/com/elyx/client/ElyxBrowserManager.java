package com.elyx.client;

import java.awt.Toolkit;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;

import net.minecraft.client.Minecraft;

import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefMessageRouter;
import org.cef.browser.CefFrame;
import org.cef.browser.ElyxOsrBrowser;
import org.cef.callback.CefQueryCallback;
import org.cef.callback.CefJSDialogCallback;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefJSDialogHandler.JSDialogType;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefLoadHandler;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.cef.misc.BoolRef;

/**
 * Owns the single JCEF application/client/browser used by the ELYX in-game
 * interface. The browser stays alive between screen openings so the page and
 * its localStorage state are preserved and CEF's process lifecycle stays sane.
 */
public final class ElyxBrowserManager {
    private static final String TAG = "[ELYX-Browser] ";
    private static final Logger LOG = LogManager.getLogger("ELYX-Browser");
    private static final String[] REQUIRED_NATIVE_FILES = {
        "chrome_elf.dll",
        "libcef.dll",
        "jcef.dll",
        "jcef_helper.exe",
        "d3dcompiler_47.dll",
        "libEGL.dll",
        "libGLESv2.dll",
        "icudtl.dat",
        "resources.pak",
        "v8_context_snapshot.bin",
        "locales/en-US.pak"
    };
    private static final String[] MODULE_PAGE_PATHS = {
        "hud/armor-status.html", "hud/block-info.html", "hud/boss-bar.html",
        "hud/chat-time.html", "hud/chat.html", "hud/clock.html", "hud/compass.html",
        "hud/coordinates-hud.html", "hud/coordinates.html", "hud/cps.html",
        "hud/direction-hud.html", "hud/direction.html", "hud/fps.html",
        "hud/item-counter.html", "hud/item-durability.html",
        "hud/keystrokes.html", "hud/memory.html", "hud/ping.html",
        "hud/player-effects.html", "hud/playtime.html", "hud/potion-effects.html",
        "hud/potion-hud.html", "hud/scoreboard.html", "hud/server-info.html",
        "hud/stopwatch.html", "hud/tab-editor.html", "hud/tab-list.html",
        "pvp/combo-counter.html", "pvp/hit-counter.html",
        "pvp/pvp-info.html", "pvp/reach-display.html", "pvp/session-stats.html",
        "pvp/target-hud.html",
        "utility/auto-gg.html", "utility/fps-limiter.html", "utility/low-graphics.html",
        "utility/screenshot-preview.html", "utility/screenshot.html",
        "utility/toggle-sneak.html", "utility/toggle-sprint.html", "utility/waypoints.html",
        "visual/animations.html", "visual/block-overlay.html", "visual/crosshair.html",
        "visual/damage-tint.html", "visual/enchantment-glint.html", "visual/fov-changer.html",
        "visual/fullbright.html", "visual/hit-color.html", "visual/hitboxes.html",
        "visual/item-physics.html", "visual/menu-blur.html", "visual/particles.html",
        "visual/saturation.html", "visual/time-changer.html", "visual/weather.html",
        "visual/zoom.html"
    };
    private static final String[] INTERFACE_ASSETS = {
        "index.html",
        "clickgui.html",
        "hud-editor.html",
        "elyx-logo.png",
        "icon.png"
    };
    private static final String[] MODULE_IDS;
    private static final Map<String, String> MODULE_PATHS_BY_ID;

    static {
        String[] ids = new String[MODULE_PAGE_PATHS.length];
        Map<String, String> paths = new LinkedHashMap<String, String>();
        for (int i = 0; i < MODULE_PAGE_PATHS.length; i++) {
            String relativePath = MODULE_PAGE_PATHS[i];
            String filename = relativePath.substring(relativePath.lastIndexOf('/') + 1);
            String id = filename.substring(0, filename.length() - ".html".length());
            ids[i] = id;
            paths.put(id, relativePath);
        }
        MODULE_IDS = ids;
        MODULE_PATHS_BY_ID = Collections.unmodifiableMap(paths);
    }

    private static final ElyxBrowserManager INSTANCE = new ElyxBrowserManager();

    public interface Listener {
        void onLoadState(boolean loading, boolean canGoBack, boolean canGoForward);
        void onLoadError(String errorCode, String errorText, String failedUrl);
        void onConsoleMessage(String message, String source, int line, boolean error);
        void onJsDialog(JsDialog dialog);
        void onBrowserClosed();
    }

    public interface JsBridgeHandler {
        boolean onQuery(CefBrowser browser, String request, CefQueryCallback callback);
    }

    public static final class JsDialog {
        public static final int TYPE_ALERT = 0;
        public static final int TYPE_CONFIRM = 1;
        public static final int TYPE_PROMPT = 2;

        public final int type;
        public final String message;
        public final String defaultPrompt;

        private final CefJSDialogCallback callback;
        private final AtomicBoolean finished = new AtomicBoolean();

        JsDialog(int type, String message, String defaultPrompt, CefJSDialogCallback callback) {
            this.type = type;
            this.message = message == null ? "" : message;
            this.defaultPrompt = defaultPrompt == null ? "" : defaultPrompt;
            this.callback = callback;
        }

        public void continueWith(final boolean accepted, final String text) {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            final CefJSDialogCallback cb = callback;
            if (cb == null) {
                return;
            }
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    try {
                        LOG.info(TAG + "JS dialog Continue(" + accepted + ", " + text + ")");
                        cb.Continue(accepted, text == null ? "" : text);
                    } catch (Throwable error) {
                        LOG.warn(TAG + "JS dialog callback failed: " + error, error);
                    }
                }
            });
        }

        public void cancel() {
            continueWith(false, "");
        }
    }

    private final Object lock = new Object();
    private CefApp app;
    private CefClient client;
    private CefMessageRouter messageRouter;
    private ElyxOsrBrowser browser;
    private File browserDir;
    private File moduleDir;
    private String loadedPage;
    private boolean loadedIngame;
    private boolean started;
    private String startupError;

    private volatile Listener listener;
    private volatile JsBridgeHandler jsBridgeHandler;
    private volatile JsDialog pendingDialog;
    private volatile boolean loading;
    private volatile boolean lastReportedLoading;
    private volatile boolean closed;
    private volatile boolean htmlModalOpen;

    private ElyxBrowserManager() {
    }

    public static ElyxBrowserManager get() {
        return INSTANCE;
    }

    public ElyxOsrBrowser getBrowser() {
        synchronized (lock) {
            return browser;
        }
    }

    public void loadInterface(String pageName, boolean ingame) throws IOException {
        if (pageName == null || !isInterfacePage(pageName)) {
            throw new IOException("Unknown ELYX interface page: " + pageName);
        }
        synchronized (lock) {
            if (browser == null) {
                throw new IOException("ELYX browser is not started");
            }
            if (browserDir == null) {
                throw new IOException("ELYX browser directory is unavailable");
            }
            if (pageName.equals(loadedPage) && ingame == loadedIngame) {
                return;
            }
            File interfaceFile = new File(new File(browserDir, "interface"), pageName);
            if (!interfaceFile.isFile()) {
                extractInterfaceAssets(browserDir);
            }
            loadedPage = pageName;
            loadedIngame = ingame;
            String targetUrl = interfaceFile.toURI().toString()
                + (ingame ? "?ingame=1" : "");
            LOG.info(TAG + "Loading interface page=" + pageName
                + ", ingame=" + ingame + ", url=" + targetUrl);
            System.out.println(TAG + "Loading interface page=" + pageName
                + ", ingame=" + ingame + ", url=" + targetUrl);
            browser.loadURL(targetUrl);
        }
    }

    private static boolean isInterfacePage(String pageName) {
        for (String asset : INTERFACE_ASSETS) {
            if (asset.equals(pageName)) {
                return true;
            }
        }
        return false;
    }

    public CefClient getClient() {
        synchronized (lock) {
            return client;
        }
    }

    public File getModulePage(String moduleId) {
        String relativePath = moduleId == null ? null : MODULE_PATHS_BY_ID.get(moduleId);
        if (moduleDir == null || relativePath == null) {
            return null;
        }
        return new File(moduleDir, relativePath);
    }

    public String[] getModuleIds() {
        return MODULE_IDS;
    }

    public void setJsBridgeHandler(JsBridgeHandler handler) {
        jsBridgeHandler = handler;
    }

    public boolean isLoading() {
        return loading;
    }

    /** Updated from the page title so ESC can close an HTML modal before closing the screen. */
    public boolean isHtmlModalOpen() {
        return htmlModalOpen;
    }

    public void attach(Listener newListener) {
        listener = newListener;
    }

    public void detach(Listener oldListener) {
        if (listener == oldListener) {
            listener = null;
        }
        JsDialog dialog = pendingDialog;
        pendingDialog = null;
        if (dialog != null) {
            dialog.cancel();
        }
    }

    public void setViewSize(int width, int height) {
        ElyxOsrBrowser b = getBrowser();
        if (b != null) {
            b.setViewSize(width, height);
        }
    }

    public void setFocused(boolean focused) {
        ElyxOsrBrowser b = getBrowser();
        if (b != null) {
            try {
                b.setWindowVisibility(focused);
                b.setFocus(focused);
                if (focused) {
                    b.requestRepaint();
                }
            } catch (Throwable error) {
                LOG.warn(TAG + "Could not change browser focus: " + error);
            }
        }
    }

    public ElyxOsrBrowser ensureStarted(Minecraft mc, int width, int height) throws Exception {
        return ensureStarted(mc, width, height, "clickgui.html", true);
    }

    public ElyxOsrBrowser ensureStarted(Minecraft mc, int width, int height,
            String pageName, boolean ingame) throws Exception {
        synchronized (lock) {
            if (browser != null) {
                if (pageName != null) {
                    loadInterface(pageName, ingame);
                }
                return browser;
            }
            if (startupError != null) {
                throw new IllegalStateException(startupError);
            }
            try {
                File gameDir = mc.mcDataDir;
                if (gameDir == null) {
                    gameDir = new File(".");
                }
                browserDir = new File(gameDir, "elyx-browser").getCanonicalFile();
                if (!browserDir.isDirectory() && !browserDir.mkdirs()) {
                    throw new IOException("Could not create browser directory: " + browserDir);
                }

                String initialPage = pageName == null ? "clickgui.html" : pageName;
                if (!isInterfacePage(initialPage)) {
                    throw new IOException("Unknown ELYX interface page: " + initialPage);
                }
                File bundle = findBundle(gameDir);
                validateWindowsBundle(bundle);
                prepareWindowsNativeEnvironment(bundle);
                extractInterfaceAssets(browserDir);
                File interfaceFile = new File(new File(browserDir, "interface"), initialPage);
                moduleDir = extractModulePages(browserDir);
                loadedPage = initialPage;
                loadedIngame = ingame;
                String url = interfaceFile.toURI().toString()
                    + (ingame ? "?ingame=1" : "");

                LOG.info(TAG + "Starting JCEF (bundle=" + bundle + ", page=" + url + ")");
                System.out.println(TAG + "Starting JCEF (bundle=" + bundle + ", page=" + url + ")");

                // Initialise AWT/jawt before JCEF's CefInitializer tries to load it.
                Toolkit.getDefaultToolkit();

                CefAppBuilder builder = new CefAppBuilder();
                builder.setInstallDir(bundle);
                builder.setSkipInstallation(true);

                CefSettings settings = builder.getCefSettings();
                settings.windowless_rendering_enabled = true;
                settings.log_severity = CefSettings.LogSeverity.LOGSEVERITY_INFO;
                settings.log_file = new File(browserDir, "cef.log").getAbsolutePath();
                settings.browser_subprocess_path =
                    new File(bundle, "jcef_helper.exe").getCanonicalPath();
                settings.resources_dir_path = bundle.getCanonicalPath();
                settings.locales_dir_path = new File(bundle, "locales").getCanonicalPath();
                File cacheDir = new File(browserDir, "cache");
                if (!cacheDir.isDirectory() && !cacheDir.mkdirs()) {
                    throw new IOException("Could not create browser cache directory: " + cacheDir);
                }
                settings.cache_path = cacheDir.getAbsolutePath();
                builder.addJcefArgs("disable-gpu", "disable-gpu-compositing", "no-sandbox");
                builder.setAppHandler(new MavenCefAppHandlerAdapter() { });

                app = builder.build();
                LOG.info(TAG + "CefApp ready: state=" + CefApp.getState());
                System.out.println(TAG + "CefApp ready: state=" + CefApp.getState());

                client = app.createClient();
                installHandlers(client);

                ElyxOsrBrowser created = ElyxOsrBrowser.create(client, url, width, height);
                browser = created;
                started = true;
                LOG.info(TAG + "OSR browser created (" + width + "x" + height + ")");
                System.out.println(TAG + "OSR browser created (" + width + "x" + height + ")");
                return browser;
            } catch (Throwable error) {
                startupError = describe(error);
                LOG.error(TAG + "Browser startup failed: " + startupError, error);
                error.printStackTrace();
                throw error instanceof Exception ? (Exception) error : new RuntimeException(error);
            }
        }
    }

    private void installHandlers(CefClient cefClient) {
        messageRouter = CefMessageRouter.create(new CefMessageRouterHandlerAdapter() {
            @Override
            public boolean onQuery(CefBrowser cefBrowser, CefFrame frame, long queryId,
                    String request, boolean persistent, CefQueryCallback callback) {
                JsBridgeHandler handler = jsBridgeHandler;
                return handler != null && handler.onQuery(cefBrowser, request, callback);
            }
        });
        cefClient.addMessageRouter(messageRouter);

        cefClient.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadingStateChange(CefBrowser cefBrowser, boolean isLoading,
                    boolean canGoBack, boolean canGoForward) {
                if (cefBrowser != browser) {
                    return;
                }
                loading = isLoading;
                if (isLoading != lastReportedLoading) {
                    lastReportedLoading = isLoading;
                    LOG.info(TAG + "Loading state changed: loading=" + isLoading);
                }
                Listener l = listener;
                if (l != null) {
                    l.onLoadState(isLoading, canGoBack, canGoForward);
                }
            }

            @Override
            public void onLoadEnd(CefBrowser cefBrowser, CefFrame frame, int httpStatusCode) {
                if (cefBrowser == browser && frame != null && frame.isMain()) {
                    String loadedUrl = frame.getURL();
                    updateLoadedLocation(loadedUrl);
                    LOG.info(TAG + "Page load finished: status=" + httpStatusCode
                        + " url=" + loadedUrl);
                }
            }

            @Override
            public void onLoadError(CefBrowser cefBrowser, CefFrame frame,
                    CefLoadHandler.ErrorCode errorCode, String errorText, String failedUrl) {
                if (errorCode == CefLoadHandler.ErrorCode.ERR_ABORTED) {
                    return;
                }
                if (cefBrowser != browser) {
                    LOG.warn(TAG + "Module page load error: " + errorCode + " (" + errorText
                        + ") url=" + failedUrl);
                    return;
                }
                String code = errorCode == null ? "UNKNOWN" : errorCode.name();
                LOG.warn(TAG + "Page load error: " + code + " (" + errorText + ") url=" + failedUrl);
                if (frame == null || frame.isMain()) {
                    synchronized (lock) {
                        loadedPage = null;
                        loadedIngame = false;
                    }
                }
                Listener l = listener;
                if (l != null && (frame == null || frame.isMain())) {
                    l.onLoadError(code, String.valueOf(errorText), String.valueOf(failedUrl));
                }
            }
        });

        cefClient.addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override
            public boolean onConsoleMessage(CefBrowser cefBrowser, CefSettings.LogSeverity level,
                    String message, String source, int line) {
                if (cefBrowser != browser) {
                    if (level == CefSettings.LogSeverity.LOGSEVERITY_ERROR
                            || level == CefSettings.LogSeverity.LOGSEVERITY_FATAL) {
                        LOG.warn(TAG + "[module console] " + message + " (" + source + ":" + line + ")");
                    }
                    return false;
                }
                boolean error = level == CefSettings.LogSeverity.LOGSEVERITY_ERROR
                    || level == CefSettings.LogSeverity.LOGSEVERITY_FATAL;
                String prefix = TAG + "[console" + (error ? "/ERROR" : "") + "] ";
                LOG.info(prefix + message + " (" + source + ":" + line + ")");
                Listener l = listener;
                if (l != null) {
                    l.onConsoleMessage(message, source, line, error);
                }
                return false;
            }

            @Override
            public void onTitleChange(CefBrowser cefBrowser, String title) {
                if (cefBrowser != browser) {
                    return;
                }
                String value = title == null ? "" : title;
                htmlModalOpen = value.contains("[modal]");
                LOG.info(TAG + "Page title: " + value);
            }
        });

        cefClient.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override
            public boolean onBeforePopup(CefBrowser cefBrowser, CefFrame frame,
                    String targetUrl, String targetFrameName) {
                LOG.info(TAG + "Blocked popup window: " + targetUrl);
                return true;
            }

            @Override
            public void onAfterCreated(CefBrowser cefBrowser) {
                LOG.info(TAG + "CEF browser created: id=" + cefBrowser.getIdentifier());
            }

            @Override
            public void onBeforeClose(CefBrowser cefBrowser) {
                if (cefBrowser == browser) {
                    closed = true;
                    LOG.info(TAG + "CEF interface browser closing");
                    Listener l = listener;
                    if (l != null) {
                        l.onBrowserClosed();
                    }
                }
            }
        });

        cefClient.addJSDialogHandler(new CefJSDialogHandlerAdapter() {
            @Override
            public boolean onJSDialog(CefBrowser cefBrowser, String originUrl,
                    JSDialogType dialogType, String messageText, String defaultPromptText,
                    CefJSDialogCallback callback, BoolRef suppressMessage) {
                if (cefBrowser != browser) {
                    callback.Continue(false, "");
                    return true;
                }
                int type;
                if (dialogType == JSDialogType.JSDIALOGTYPE_PROMPT) {
                    type = JsDialog.TYPE_PROMPT;
                } else if (dialogType == JSDialogType.JSDIALOGTYPE_CONFIRM) {
                    type = JsDialog.TYPE_CONFIRM;
                } else {
                    type = JsDialog.TYPE_ALERT;
                }
                LOG.info(TAG + "JS dialog requested: type=" + dialogType + " message=" + messageText
                    + " default=" + defaultPromptText + " listener=" + (listener != null)
                    + " thread=" + Thread.currentThread().getName());
                JsDialog dialog = new JsDialog(type, messageText, defaultPromptText, callback);
                pendingDialog = dialog;
                Listener l = listener;
                if (l != null) {
                    l.onJsDialog(dialog);
                } else {
                    dialog.cancel();
                }
                return true;
            }
        });
    }

    private static File findBundle(File gameDir) throws IOException {
        List<File> candidates = new ArrayList<File>();
        String configured = System.getProperty("elyx.jcef.bundle");
        if (configured != null && !configured.trim().isEmpty()) {
            candidates.add(new File(configured.trim()));
        }
        // Minecraft's mcDataDir may be relative ("."), so resolve it before
        // asking for the parent directory (forge/run -> forge).
        File canonicalGameDir = gameDir.getCanonicalFile();
        candidates.add(new File(canonicalGameDir, "jcef-bundle"));
        candidates.add(new File(canonicalGameDir, "config/elyx/jcef-bundle"));
        File parent = canonicalGameDir.getParentFile();
        if (parent != null) {
            candidates.add(new File(parent, "jcef-bundle"));
        }
        File cwd = new File(System.getProperty("user.dir", "."));
        candidates.add(new File(cwd, "jcef-bundle"));
        candidates.add(new File(cwd, "forge/jcef-bundle"));

        StringBuilder checked = new StringBuilder();
        for (File candidate : candidates) {
            File canonical = candidate.getCanonicalFile();
            if (checked.length() > 0) {
                checked.append(", ");
            }
            checked.append(canonical.getPath());
            if (isBundleDirectory(canonical)) {
                return canonical;
            }
        }
        throw new IOException("JCEF native bundle not found. Put the extracted windows-amd64 JCEF "
            + "bundle in <gameDir>/jcef-bundle (the repository has it at forge/jcef-bundle) or set "
            + "-Delyx.jcef.bundle=<path>. Checked: " + checked);
    }

    private static boolean isBundleDirectory(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return false;
        }
        return new File(dir, "jcef.dll").isFile() && new File(dir, "libcef.dll").isFile();
    }

    private static void validateWindowsBundle(File bundle) throws IOException {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!osName.startsWith("windows")) {
            throw new IOException("The configured JCEF bundle is windows-amd64, but this OS is "
                + System.getProperty("os.name"));
        }
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (!"64".equals(System.getProperty("sun.arch.data.model"))
            || !("amd64".equals(arch) || "x86_64".equals(arch))) {
            throw new IOException("The configured JCEF bundle requires a 64-bit x64 JVM; "
                + "os.arch=" + arch + ", sun.arch.data.model="
                + System.getProperty("sun.arch.data.model"));
        }
        for (String required : REQUIRED_NATIVE_FILES) {
            File file = new File(bundle, required);
            if (!file.isFile()) {
                throw new IOException("JCEF Windows bundle is missing required file: " + file);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void prepareWindowsNativeEnvironment(File bundle) throws IOException {
        String javaHome = System.getProperty("java.home");
        if (javaHome == null || javaHome.trim().isEmpty()) {
            throw new IOException("java.home is not set; cannot locate the Java AWT native library");
        }
        File javaBin = new File(javaHome, "bin").getCanonicalFile();
        File jawt = new File(javaBin, "jawt.dll");
        if (!jawt.isFile()) {
            throw new IOException("jawt.dll was not found beside this Java runtime: " + jawt);
        }

        String nativePath = prependPathEntry(
            prependPathEntry(System.getProperty("java.library.path", ""), javaBin),
            bundle);
        System.setProperty("java.library.path", nativePath);

        String processPath = prependPathEntry(
            prependPathEntry(System.getenv("PATH"), javaBin),
            bundle);
        try {
            Class<?> processEnvironment = Class.forName("java.lang.ProcessEnvironment");
            Field environmentField = processEnvironment.getDeclaredField("theEnvironment");
            Field caseInsensitiveField =
                processEnvironment.getDeclaredField("theCaseInsensitiveEnvironment");
            environmentField.setAccessible(true);
            caseInsensitiveField.setAccessible(true);
            ((Map<String, String>) environmentField.get(null)).put("PATH", processPath);
            ((Map<String, String>) caseInsensitiveField.get(null)).put("PATH", processPath);
        } catch (ReflectiveOperationException | SecurityException error) {
            throw new IOException("Could not add the JCEF and Java native directories to the "
                + "Windows process PATH", error);
        }
        LOG.info(TAG + "Native paths configured: bundle=" + bundle.getCanonicalPath()
            + ", java.library.path=" + nativePath);
    }

    private static String prependPathEntry(String currentPath, File directory) throws IOException {
        String canonical = directory.getCanonicalPath();
        if (currentPath != null && !currentPath.trim().isEmpty()) {
            String[] entries = currentPath.split(java.util.regex.Pattern.quote(File.pathSeparator));
            for (String entry : entries) {
                if (canonical.equalsIgnoreCase(entry.trim())) {
                    return currentPath;
                }
            }
            return canonical + File.pathSeparator + currentPath;
        }
        return canonical;
    }

    private void updateLoadedLocation(String url) {
        if (url == null) {
            return;
        }
        int queryIndex = url.indexOf('?');
        String withoutQuery = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        String query = queryIndex >= 0 ? url.substring(queryIndex + 1) : "";
        int slash = withoutQuery.lastIndexOf('/');
        String filename = slash >= 0 ? withoutQuery.substring(slash + 1) : withoutQuery;
        if (!isInterfacePage(filename)) {
            return;
        }
        boolean ingame = query.contains("ingame=1");
        synchronized (lock) {
            loadedPage = filename;
            loadedIngame = ingame;
        }
    }

    private static void extractInterfaceAssets(File browserDir) throws IOException {
        File htmlDir = new File(browserDir, "interface");
        ensureDirectory(htmlDir);
        for (String asset : INTERFACE_ASSETS) {
            extractResource("/assets/elyx/html/" + asset, new File(htmlDir, asset));
        }
        File staleLogo = new File(htmlDir, "elyx-logo.webp");
        if (staleLogo.isFile()) {
            try {
                Files.delete(staleLogo.toPath());
            } catch (IOException error) {
                LOG.warn(TAG + "Could not remove stale interface asset: " + staleLogo);
            }
        }
    }

    private static File extractModulePages(File browserDir) throws IOException {
        File targetRoot = new File(browserDir, "modules");
        ensureDirectory(targetRoot);
        for (String relativePath : MODULE_PAGE_PATHS) {
            extractResource("/assets/elyx/modules/" + relativePath,
                new File(targetRoot, relativePath));
        }
        extractResource("/assets/elyx/modules/module-theme.css",
            new File(targetRoot, "module-theme.css"));
        return targetRoot;
    }

    private static void extractResource(String resource, File target) throws IOException {
        InputStream in = ElyxBrowserManager.class.getResourceAsStream(resource);
        if (in == null) {
            throw new IOException("Packaged ELYX resource not found: " + resource);
        }
        byte[] data;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            data = out.toByteArray();
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
        File parent = target.getParentFile();
        if (parent != null) {
            ensureDirectory(parent);
        }
        if (target.isFile() && target.length() == data.length) {
            byte[] existing = Files.readAllBytes(target.toPath());
            if (Arrays.equals(existing, data)) {
                return;
            }
        }
        Files.write(target.toPath(), data);
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Could not create ELYX directory: " + directory);
        }
    }

    public static String describe(Throwable error) {
        if (error == null) {
            return "Unknown error";
        }
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        String name = root.getClass().getSimpleName();
        if (message == null || message.trim().isEmpty()) {
            return name;
        }
        return name + ": " + message;
    }
}
