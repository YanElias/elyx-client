# ELYX individual module pages

The `hud/`, `pvp/`, `visual/` and `utility/` directories contain one independent HTML document per module listed in `interface/index.html` (59 modules total).

Every page has its own `window.ELYXModule` object and isolated page state. Enabling one page must not enable any other page. Load the page for each enabled module, and composite its transparent OSR output independently. A shared Chromium subprocess/runtime may be reused, but do not merge all widgets into one page or share enabled state.

All 59 pages include `module-theme.css` from this directory. The Forge resource task packages that stylesheet beside the extracted module pages.

## Per-page JavaScript API
- `window.ELYXModule.id`
- `window.ELYXModule.update(data)`
- `window.ELYXModule.setPosition(x, y)`
- `window.ELYXModule.setScale(scale)`
- `window.ELYXModule.setVisible(boolean)`
- `window.ELYXModule.setConfig(config)` when implemented by the page

The page also accepts scoped window messages, e.g. `{type:"ELYX_MODULE_DATA", module:"keystrokes", payload:{keys:{W:true}}}`.

Pages do not fabricate Minecraft values. Forge must supply live game data. Visual and utility pages are presentation/bridge endpoints only; actual game effects and actions must be implemented in Forge before being marked functional.

In the Forge client, the main interface sends module enablement and configuration through JCEF's `cefQuery` message router. Each enabled module has independent persisted visibility, position, scale and configuration; its BGRA OSR texture is uploaded and composited on the Minecraft render thread. HUD editing is opened with F7.

The current Forge implementation provides live HUD data and the explicitly implemented actions documented in the repository README. Other pages can still be enabled and configured, but their missing Forge behavior must not be presented as working.

The earlier root-level `hud.html`, `pvp.html`, `visual.html`, and `utility.html` files are legacy grouped previews; the individual category subfolders are authoritative for integration.
