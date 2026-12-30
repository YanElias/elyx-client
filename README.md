# ELYX Client

ELYX Client is a Minecraft Forge 1.8.9 client project.

## Project layout

- `interface/index.html`: the HTML/CSS/JavaScript client interface.
- `forge/`: Forge 1.8.9 mod source and Gradle build.

## In-game HTML interface

The client GUI is rendered in Minecraft through **MCEF (Minecraft Chromium Embedded Framework)**.

1. Download the MCEF build for Minecraft **1.8.9** from the [official MCEF download page](https://montoyo.net/wd3/?modid=mcef).
2. Rename the downloaded file to `mcef-1.8.9.jar` and place it in `forge/libs/` (create the folder if needed).
3. From the `forge` folder, launch `./gradlew runClient` in Git Bash. Gradle copies the library into `run/mods/` automatically.
4. In Minecraft, press **Right Shift** to open the ELYX HTML interface. Press **ESC** to close it.

MCEF is optional. Without it, ELYX still launches and the GUI displays an installation hint. The old MCEF builds are legacy software: the maintainer warns that builds before Minecraft 1.10.2 do not work with the new Minecraft Launcher. The current integration is intended to be tested through this project's ForgeGradle development launcher first.

## Current native features

- FPS and player-coordinate HUD.
- **F8** toggles the HUD.
- **Right Shift** opens the HTML client GUI when MCEF is installed.

## Development status

- [x] Forge 1.8.9 development workspace prepared.
- [x] Initial Java HUD compiled and verified in-game.
- [x] Optional MCEF browser screen added.
- [x] HTML interface packaged into the mod JAR at `mod://elyx/index.html`.
- [ ] Verify MCEF 1.8.9 runtime and mouse/keyboard input on the development client.
- [ ] Connect HTML module controls to real Java-side modules.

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

The built mod JAR is placed in `forge/build/libs/`.
