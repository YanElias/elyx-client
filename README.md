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

- FPS and player-coordinate HUD.
- **F8** toggles the HUD.
- **Right Shift** opens the ELYX interface screen.

The module cards and settings in the HTML interface are still interface prototypes; their toggles do not activate Minecraft features yet.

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
