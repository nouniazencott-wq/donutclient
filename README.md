# Donut Client

A modular client-side Fabric mod for Minecraft **26.2**: toggleable HUD modules,
per-module keybinds, and a zoom. Built to be extended one module at a time.

## Requirements

- **JDK 25** (Minecraft 26.x requires it) — https://adoptium.net
  (the Gradle wrapper is included, so there is nothing else to install)
- IntelliJ IDEA (Community is fine) with the Minecraft Development plugin, or VS Code
- A Minecraft Java account (the dev client logs in as an offline "Player###" by default)

## First run

```bash
# 1. Set up IDE run configs + download Minecraft/Fabric
./gradlew genSources            # attaches Minecraft sources (26.x is unobfuscated)
./gradlew runClient             # launches a dev client with the mod loaded

# 2. Build a distributable jar
./gradlew build                 # -> build/libs/donutclient-0.1.0.jar
```

Drop the jar into `.minecraft/mods/` together with Fabric API, launched via the
Fabric Loader profile for 26.2 — or hand players the installer below, which
does all of that for them.

## Windows installer

```bash
installer/build.sh              # -> dist/DonutClientInstaller.exe
```

A ready-built copy is committed at `dist/DonutClientInstaller.exe` — open it
on GitHub and press *Download raw file*. Re-run the script and commit the
result whenever the mod changes.

One file that players double-click. The mod, Fabric API and the Fabric Loader
profile are bundled inside it, so it works offline and needs no Java or Fabric
know-how. It:

- installs Fabric Loader for 26.2 into the Minecraft Launcher
- puts the mods in their own game folder (`.minecraft/donutclient`) so they
  can't clash with mods for other versions — or in the main folder if the box
  is unticked
- adds a "Donut Client" profile to the launcher
- updates, repairs and uninstalls (worlds and settings are never deleted)

For scripts: `DonutClientInstaller.exe --silent [--uninstall] [--shared] [--dir <folder>]`.

Building it needs Go 1.24+ and `x86_64-w64-mingw32-windres` on top of the JDK
(Debian/Ubuntu: `apt install binutils-mingw-w64-x86-64`); it cross-compiles
from Linux, macOS or WSL. The exe is not code-signed, so the first run shows
Windows SmartScreen's "Windows protected your PC" — *More info → Run anyway*.

The exe carries unmodified copies of Fabric API (Apache-2.0) and the Fabric
Loader launcher profile, both fetched from Fabric's servers at build time.

The source is in `installer/`: `core/` is the install logic (`go test ./...`),
`gfx/` draws the window and the donut logo, and the `*_windows.go` files are
the window itself. The Fabric Loader it installs is pinned by
`installer_loader_version` in `gradle.properties`.

## Project layout

```
src/main/      common code (tiny — this mod is client-only)
src/client/    everything else
  DonutClientClient.java        entrypoint: wires events → ModuleManager
  module/Module.java         base class: toggle, keybind, onTick, onRenderHud
  module/ModuleManager.java  registry + event dispatch + keybinds
  modules/*.java             the features (FPS, Coordinates, Keystrokes, Zoom)
  hud/HudContext.java        thin facade over Minecraft's HUD drawing API
  mixin/CameraMixin          FOV hook for Zoom (the only vanilla patch)
  config/ClientConfig.java   saves enabled state to config/donutclient.json
installer/     the Windows installer (Go) — see "Windows installer" above
```

## Adding a module

1. Create `modules/MyThingModule.java` extending `Module`.
2. Override `onTick()` and/or `onRenderHud(HudContext)`.
3. Add `register(new MyThingModule());` in `ModuleManager.registerDefaults()`.
4. Add a `key.donutclient.my_thing` line to `assets/donutclient/lang/en_us.json`.

Keybinds show up automatically under *Options → Controls → DonutClient Modules*.

## Things to know about modding 26.x

- No Yarn/Intermediary mappings anymore — the game ships unobfuscated, so class
  names are Mojang's (`Minecraft`, `GuiGraphics…`, `KeyMapping`, `Identifier`).
- The Loom plugin id is `net.fabricmc.fabric-loom` (not `fabric-loom`), and mod
  deps use `implementation`, not `modImplementation`.
- The rendering pipeline was rewritten in 26.1. If `HudContext` fails to compile,
  the method names on `GuiGraphicsExtractor` moved — that's the one file to fix.
- A held key auto-repeats and every repeat counts as a `consumeClick()`.
  `ModuleManager` acts once per physical press; hold-style modules (Zoom)
  override `isHoldToActivate()` instead of toggling.
- Fabric docs: https://docs.fabricmc.net/develop/ · Versions: https://fabricmc.net/develop

## Roadmap ideas

- Click GUI (`Screen` subclass) to toggle modules with the mouse — bind to Right Shift
- Draggable HUD positions saved in config
- Armor/potion status HUD, CPS counter, reach display, server ping
- Fullbright (gamma override), hit-colour/particle tweaks
- Discord Rich Presence, cosmetics (capes via a custom `PlayerRenderer` layer)
