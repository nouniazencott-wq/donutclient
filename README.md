# Donut Client

A modular client-side Fabric mod for Minecraft **26.2**: toggleable HUD modules,
per-module keybinds, a zoom, and a **schematic build guide**. Built to be
extended one module at a time.

## Install (no building needed)

1. Install **Fabric Loader** for Minecraft **26.2** (https://fabricmc.net/use/installer/).
2. Put these in `.minecraft/mods/`:
   - `dist/donutclient-0.1.0.jar` from this repo
   - **Fabric API** for 26.2 (https://modrinth.com/mod/fabric-api)
3. Start the game with the Fabric profile. Press **Right Shift** in game for the menu.

## Modules

| Module | Category | Default key | What it does |
|---|---|---|---|
| Click GUI | Misc | Right Shift | Menu: click to toggle modules, drag panels |
| FPS | HUD | – | Frames per second |
| Ping | HUD | – | Your ping (multiplayer only), coloured by quality |
| CPS | HUD | – | Left / right clicks per second |
| Clock | HUD | – | Real-world time |
| Coordinates | HUD | – | XYZ and facing |
| Potions | HUD | – | Active effects with level and time left |
| Armor | HUD | – | Armor + held item with durability (red under 20%) |
| Keystrokes | HUD | K | WASD / mouse overlay |
| Toggle Sprint | Movement | – | Holds sprint for you (same as vanilla's toggle option) |
| Zoom | Render | C (hold) | Smooth OptiFine-style zoom |
| Fullbright | Render | G | See in the dark (visual only) |
| Schematic | Build | B | Schematic build guide (below) |

All keys can be changed in *Options → Controls → Donut Client Modules*.
Which modules are on is saved to `config/donutclient.json`.

## Schematic build guide

Shows you how to build a schematic by hand. It **does not place blocks for you**
(no printer or auto-build), so it stays within the rules of servers like
DonutSMP that ban automation.

1. Put `.litematic`, `.schem` (Sponge v2/v3, WorldEdit) or `.nbt` (structure block)
   files in `.minecraft/schematics/`. This is the same folder Litematica uses.
2. Stand where the build's corner should go and run `/schem load <file>`
   (Tab completes the file name).
3. Line it up with `/schem move <dx> <dy> <dz>`, `/schem here` and `/schem rotate`.

In the world:

| Colour | Meaning |
|---|---|
| Blue ghost | Block still missing |
| Red | Wrong block (or something that should be air) |
| Yellow | Right block, wrong rotation/state |
| Bright green (drawn through walls) | **Next block to place**, lowest layer first, then nearest |

The top-right HUD panel shows progress %, the next block and its coordinates,
and the materials you're short of compared with your inventory. Press **B** to
hide or show the overlay.

| Command | What it does |
|---|---|
| `/schem list` | List schematic files |
| `/schem load <file>` | Load and place at your feet |
| `/schem unload` | Remove it |
| `/schem here` | Move it to where you stand |
| `/schem move <dx> <dy> <dz>` | Nudge it |
| `/schem rotate` | Rotate 90° clockwise |
| `/schem layer <y>` / `/schem layer all` | Show one layer at a time |
| `/schem materials` | Full materials list in chat (have / need) |
| `/schem info` | Size, position, rotation, progress |

All of this runs client-side. Commands are never sent to the server.

## Requirements

- **JDK 25** (Minecraft 26.x requires it) — https://adoptium.net
- IntelliJ IDEA (Community is fine) with the Minecraft Development plugin, or VS Code
- A Minecraft Java account (the dev client logs in as an offline "Player###" by default)

## First run

```bash
# 1. Generate the gradle wrapper jar (only needed once; gradle-wrapper.jar is not committed)
gradle wrapper --gradle-version 9.4.0        # if you have Gradle installed
#   …or open the folder in IntelliJ and let it import the project.

# 2. Set up IDE run configs + download Minecraft/Fabric
./gradlew genSources            # attaches Minecraft sources (26.x is unobfuscated)
./gradlew runClient             # launches a dev client with the mod loaded

# 3. Build a distributable jar
./gradlew build                 # -> build/libs/donutclient-0.1.0.jar
```

Drop the jar into `.minecraft/mods/` together with Fabric API, launched via the
Fabric Loader profile for 26.2.

## Project layout

```
src/main/      common code (tiny — this mod is client-only)
src/client/    everything else
  DonutClientClient.java        entrypoint: wires events → ModuleManager
  module/Module.java         base class: toggle, keybind, onTick, onRenderHud
  module/ModuleManager.java  registry + event dispatch + keybinds
  modules/*.java             the features (FPS, Coordinates, Keystrokes, Zoom, Schematic)
  schematic/                 schematic loader (.litematic/.schem/.nbt), placement + scans, /schem
  hud/HudContext.java        thin facade over Minecraft's HUD drawing API
  gui/ClickGuiScreen.java    the Right Shift menu
  mixin/CameraMixin          FOV hook for Zoom (Camera#calculateFov)
  mixin/LightmapMixin        brightness hook for Fullbright
  config/ClientConfig.java   saves enabled state to config/donutclient.json
```

## Adding a module

1. Create `modules/MyThingModule.java` extending `Module`.
2. Override `onTick()` and/or `onRenderHud(HudContext)`.
3. Add `register(new MyThingModule());` in `ModuleManager.registerDefaults()`.
4. Add a `key.donutclient.my_thing` line to `assets/donutclient/lang/en_us.json`.

Keybinds show up automatically under *Options → Controls → DonutClient Modules*.

## Things to know about modding 26.x

- No Yarn/Intermediary mappings anymore — the game ships unobfuscated, so class
  names are Mojang's (`Minecraft`, `GuiGraphics…`, `KeyMapping`, `ResourceLocation`).
- The Loom plugin id is `net.fabricmc.fabric-loom` (not `fabric-loom`), and mod
  deps use `implementation`, not `modImplementation`.
- The rendering pipeline was rewritten in 26.1. If `HudContext` fails to compile,
  the method names on `GuiGraphicsExtractor` moved — that's the one file to fix.
- Fabric docs: https://docs.fabricmc.net/develop/ · Versions: https://fabricmc.net/develop

## Roadmap ideas

- Draggable HUD positions saved in config
- Custom crosshair, hit-colour/particle tweaks
- Discord Rich Presence, cosmetics (capes via a custom `PlayerRenderer` layer)
