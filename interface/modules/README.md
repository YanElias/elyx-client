# ELYX module renderers

These four transparent HTML renderers are grouped by the categories already present in `interface/index.html`.

- `hud.html`: HUD widgets (FPS, CPS, coordinates, direction, armor, potion effects, ping, clock, scoreboard, chat, tab list, boss bar, compass, memory, stopwatch, item counter, target HUD, server info, playtime, and aliases).
- `pvp.html`: combo counter, reach display, PvP info, CPS display, hit counter, session stats.
- `visual.html`: visual effects and rendering preferences. These deliberately do not draw fake effects in HTML; the actual effect must be implemented by Forge/LWJGL.
- `utility.html`: utility controls. Actions such as screenshot, Auto GG, FPS limiting, and waypoints require game-side event/command handling.

## Loading

Load one renderer with a query parameter, for example:

`hud.html?module=keystrokes`

The renderer is transparent and intended for JCEF OSR compositing. It does not read Minecraft state by itself.

## Java-to-JavaScript bridge contract

Call this in the browser context after the page has loaded:

```javascript
window.ELYXModules.update({
  fps: 144,
  x: 120,
  y: 64,
  z: -32,
  direction: "N"
});
```

Use the data shape appropriate to the selected module:

- `keystrokes`: `{keys: {W:true, A:false, S:false, D:true, SPACE:true}}`
- `cps`: `{left: 5, right: 2}`
- `armor-status`: `{items: [{name:"Helmet", durability:82}]}`
- `potion-effects`: `{effects: [{name:"Speed", duration:"1:24"}]}`
- `scoreboard`: `{title:"Server", lines:["Line 1","Line 2"]}`
- `tab-list`: `{players:["PlayerOne","PlayerTwo"]}`
- `boss-bar`: `{name:"Boss", progress:65}`
- `target-hud`: `{name:"Player", health:16, maxHealth:20}`
- `combo-counter`: `{combo:4, best:12}`
- `reach-display`: `{blocks:3.2}`
- `pvp-info` / `session-stats`: `{timer:"02:14", kills:3, deaths:1}`

You can also send a window message:
`{type:"ELYX_MODULE_DATA", module:"fps", payload:{fps:144}}`.

Position and scale:
`window.ELYXModules.setPosition(x, y)`,
`window.ELYXModules.setScale(scale)`,
`window.ELYXModules.setVisible(true)`.

The visual/utility pages are only the HTML side of the module architecture. Their actual Minecraft behavior still needs Forge hooks and must not be presented as implemented until those hooks exist.
