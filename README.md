# ELYX Client

ELYX Client is a Minecraft Forge 1.8.9 client project.

## Project layout

- `interface/index.html`: the HTML/CSS/JavaScript client interface.
- `forge/`: Forge 1.8.9 mod source and Gradle build.

## In-game HTML interface

The browser engine is being migrated from the incompatible legacy MCEF build to **JCEF (Java Chromium Embedded Framework)**.

- JCEF is added as a Java 8-compatible Gradle dependency.
- Its Chromium native files are downloaded and extracted on first initialization.
- The target rendering mode is off-screen rendering (OSR), so browser pixels can be uploaded to a Minecraft OpenGL texture.
- The existing HTML interface remains in `interface/index.html` and is packaged at `assets/elyx/html/index.html`.

The browser-to-OpenGL bridge is still being implemented and must be tested in the Forge 1.8.9 development client before it is considered working. Do not install or rename an MCEF JAR for this setup.

## Current native features

- FPS and player-coordinate HUD.
- **F8** toggles the HUD.
- **Right Shift** opens the ELYX interface screen (browser integration in progress).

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

The first Gradle build resolves JCEF and its Java dependencies. JCEF native Chromium files are downloaded separately on first browser initialization.

To verify that JCEF can initialize and display the existing ELYX HTML before integrating it with Minecraft, run this from `forge/`:

```bash
./gradlew runJcefTest
```

This opens a separate test window. Close it normally after checking that the interface appears. This is a diagnostic step; it does not yet mean the browser is embedded in the Minecraft screen.

The built mod JAR is placed in `forge/build/libs/`.
