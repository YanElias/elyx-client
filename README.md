# ELYX Client

ELYX Client is a Minecraft Forge 1.8.9 client project.

## Project layout

- `interface/`: HTML, CSS and JavaScript interface prototype.
- `forge/`: Forge 1.8.9 mod source and Gradle build.

## Current native features

- FPS and player-coordinate HUD.
- Press **F8** to show or hide the HUD.

## Development status

- [x] Forge 1.8.9 development workspace prepared.
- [x] Java sources compile successfully.
- [x] Development Minecraft client launches with the ELYX mod.
- [x] Initial HUD verified in-game.

## Build and run

Use a 64-bit JDK 8 installation.

From the repository root:

```powershell
cd forge
.\gradlew.bat setupDecompWorkspace
.\gradlew.bat build
.\gradlew.bat runClient
```

The built mod JAR is placed in `forge/build/libs/`.

The HTML interface is currently a separate prototype; it is not yet embedded into Minecraft. The browser-to-Java integration will be implemented as a separate, compatibility-tested step.
