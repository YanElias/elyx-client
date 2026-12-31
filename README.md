# ELYX Client

ELYX Client is a Minecraft Forge 1.8.9 client project.

## Project layout

- `interface/index.html`: the HTML/CSS/JavaScript client interface.
- `forge/`: Forge 1.8.9 mod source and Gradle build.
- `forge/jcef-bundle/`: local JCEF 152.0.6 native bundle (Windows amd64).

## In-game HTML interface

The interface is embedded in Minecraft using **JCEF (Java Chromium Embedded Framework)** with off-screen rendering:

- JCEF 152.0.6 runs on Java 8 and LWJGL 2; no Fabric, Java 17, or LWJGL 3 is required.
- `ElyxOsrBrowser` subclasses JCEF's browser and implements `CefRenderHandler` without JOGL/AWT canvases.
- Painted BGRA frames are copied into a safe buffer and uploaded to a Minecraft OpenGL texture on the render thread.
- The page is loaded from the packaged `assets/elyx/html/index.html` with `?ingame=1`, keeping `localStorage` state between openings.
- Mouse movement, clicks, wheel scrolling and keyboard input are forwarded to Chromium. `prompt()` dialogs are rendered as an in-game overlay.
- **ESC** closes an open HTML modal first, then closes the ELYX screen.
- **Right Shift** opens the ELYX interface while in game.

The mod JAR bundles only the Java classes from `jcef-api` and `jcefmaven` (no transitive Gson/commons/JOGL jars), so it does not conflict with Forge's own libraries. Native Chromium files stay outside the JAR.

### Native bundle

The native bundle is pre-extracted at `forge/jcef-bundle/`; the mod does not download or unpack native files at runtime. For development, `forge/runClient` finds it there (the game directory is `forge/run/`, and the parent directory is checked).

For a normal installation, copy the extracted Windows amd64 JCEF bundle to `<gameDir>/jcef-bundle/` (including `jcef.dll`, `libcef.dll`, `chrome_elf.dll`, `jcef_helper.exe`, CEF resources and `locales/`), or set the system property `-Delyx.jcef.bundle=<path>`. Startup validates the 64-bit JVM and required bundle files, then adds the bundle and Java AWT native directory to the process `PATH` and `java.library.path`.

## Current native features

- The 59 individual module pages are packaged from `interface/modules/{hud,pvp,visual,utility}` and loaded as separate transparent OSR browsers only while enabled.
- The in-game interface uses the `cefQuery` bridge to persist module enablement and settings in `<gameDir>/config/elyx/modules.json`.
- **Right Shift** opens the HTML interface; its key can be changed in Minecraft's Controls menu.
- **F7** opens the HUD editor; drag active modules and use `-` / `+` to adjust their individual scale.
- **F8** hides or shows the module overlays.
- **C** zooms while Zoom is enabled; **V** toggles sprint while Toggle Sprint is enabled; **N** toggles sneak while Toggle Sneak is enabled.
- **P** saves a waypoint and **F9** captures a screenshot while their respective modules are enabled.

The Forge bridge currently supplies live data for Keystrokes, FPS, CPS, coordinates, direction/compass, ping, clock, memory, playtime/stopwatch, armor/item durability, potion effects, server info, item count, target/reach/block info and waypoints. It implements Zoom, Fullbright, Crosshair, Toggle Sprint, Toggle Sneak and Screenshot actions. Other cards remain presentation-only until their Forge behavior is implemented; they are not populated with fabricated game data. Waypoints are saved coordinates and HUD distances, not 3D world markers.

Compilation does not verify in-game rendering or input. In particular, test the actual Forge client after building before treating the HUD, bridge or module actions as runtime-verified.

## Build and run

Use a 64-bit JDK 8 installation.

From the repository root:

```bash
cd forge
./gradlew setupDecompWorkspace
./gradlew build
./gradlew runClient
```

The built mod JAR is placed in `forge/build/libs/` and includes the JCEF Java classes.

To run a standalone JCEF window test from the built mod JAR (diagnostic only):

```bash
./gradlew runJcefTest
```

The browser state (HTML extraction, cache and CEF log) is stored in `<gameDir>/elyx-browser/`.
