# Shard AI

Describe a Minecraft mod in plain words. Shard AI designs it, draws the
pixel-art textures and hands you a finished `.jar` for **Minecraft 26.3 or
26.2** (Fabric). No Java to install, nothing to compile.

```
"A storm crystal ore that drops storm shards, and a storm staff
 crafted from them that calls lightning where I look."
                         │
                         ▼
   storm_crystal-1.0.0-mc26.3.jar   ← drop it in your mods folder
```

## How a web page can make a .jar

Every mod Shard AI makes is built around the same **pre-compiled engine**
([`engine/`](engine/)). The AI does not write Java. It writes one small file,
`mod.json`, that describes the mod (items, blocks, mobs, commands, keys, HUD,
and what happens when) and draws the textures as text grids. Then, in the
browser or in Node:

1. The description is checked completely ([`core/definition.js`](core/definition.js)).
   Anything the engine does not know is sent back to the AI to fix.
2. Every resource file a mod needs (names, models, loot tables, tags, recipes,
   ore generation) is generated from the description, from templates that were
   verified on a real server of each Minecraft version. The AI never writes
   those formats.
3. The engine's class files are renamed into the mod's own package
   (`shardmods.<mod id>`), so several Shard AI mods can be installed together.
4. Everything is zipped into the `.jar` ([`core/jar.js`](core/jar.js)).
   Fabric API can be placed inside the jar too, so the player needs nothing else.

### Minecraft versions

Pick **26.3** or **26.2** before making a mod (the switch on the page, or
`--mc 26.2`). A `.jar` only loads on the version it was made for; the file name
says which (`...-mc26.2.jar`).

The description of a mod is the same for both versions, so a finished mod can be
packed again for the other one without asking the AI: use the "For Minecraft"
switch next to the download button, or `shard rebuild`. What differs is handled
by Shard AI: the engine is compiled once per version (they differ in two small
classes), 26.2 uses older file formats for loot tables and ore generation, and
each version has its own Fabric API build.

At game start the engine reads `shard_mod.json` from its own jar and creates
the mod from it.

Because nothing is compiled, the result cannot have compile errors, and making a
mod takes one short AI reply instead of thousands of lines of Java.

## Run it

**Inside Claude:** the page in `web/` is published as an artifact. It runs on
your Claude account and builds the `.jar` in the page. (Pages there may only
save certain file types, so the `.jar` arrives inside a small zip.)

**On your computer:** you need [Node.js 20+](https://nodejs.org) and an
Anthropic API key (create one at <https://platform.claude.com>).

```bash
cd shard-ai
```

```bash
npm install
```

```bash
export ANTHROPIC_API_KEY=sk-ant-...
```

```bash
npm start
```

Open <http://localhost:4747>, type an idea, press **Make my mod**, then
**Download mod (.jar)**.

On Windows PowerShell, set the key with `$env:ANTHROPIC_API_KEY = "sk-ant-..."`.

### From the terminal

```bash
node bin/shard.js "a sword that shoots fireballs, 3 second cooldown"
```

```bash
node bin/shard.js change fire_sword "make the fireballs bigger"
```

```bash
node bin/shard.js --cheats "press F to fly in survival"
```

```bash
node bin/shard.js --mc 26.2 "a ruby ore with ruby tools"
```

```bash
node bin/shard.js rebuild fire_sword --mc 26.2
```

`--mc` picks the Minecraft version (26.3 if you leave it out). `rebuild` packs a
mod you already made for another version; it needs no API key.

The `.jar` is written to `shard-ai/mods/<mod_id>/` (change with `--out <dir>`).

### Playing a mod

1. Install [Fabric Loader](https://fabricmc.net/use/installer/) for the
   Minecraft version the mod was made for. This is needed once per version;
   Minecraft cannot load any mod without a loader.
2. Put the `.jar` in `.minecraft/mods`. If Fabric API was not put inside the
   jar, add [Fabric API](https://modrinth.com/mod/fabric-api) next to it.
3. Start the game with the Fabric profile.

If the game says the mod is incompatible, the `.jar` was made for the other
Minecraft version: rebuild it for yours.

### Settings

| Variable | Default | What it does |
|---|---|---|
| `ANTHROPIC_API_KEY` | none | Your key. Making a mod spends API credit. |
| `SHARD_MODEL` | `claude-opus-5-5` | Which Claude model designs the mod. |
| `SHARD_EFFORT` | `high` | How hard it thinks: `low`, `medium`, `high`, `xhigh`, `max`. |
| `SHARD_MODS_DIR` | `./mods` | Where finished mods are saved. |
| `PORT` | `4747` | Port for the web app. |
| `SHARD_JAVA_HOME` | `JAVA_HOME`, then `java` on PATH | Only for Java source mode: the JDK that compiles. |

Refusal fallback is switched on: if the model's safety filter wrongly declines
a harmless idea (say, a TNT cannon), the API retries it on another model.

## What the mods can do

Items, tools, weapons, armor, food, blocks, ores and their world generation,
mobs based on vanilla ones (zombie, husk, skeleton, spider, creeper, cow, pig,
chicken) with their own stats, size and drops, custom status effects, recipes,
commands, key bindings, HUD text, saved per-player numbers and places, and
reactions to things that happen: right-click, hit, break, kill, take damage,
every tick. About forty actions are available (lightning, explosions,
projectiles, teleporting, effects, spawning, particles, sounds, running any
Minecraft command, and so on); the full list is in
[`core/prompt-instant.js`](core/prompt-instant.js).

Not possible: new mob shapes or animations, new sounds, custom screens,
structures, new dimensions.

### Java source mode

Tick "Give me Java source code instead" (or pass `--java`) to get a full
Fabric source project instead of a jar. Source projects are written for
Minecraft 26.3 only, because the modding reference the AI works from was checked
against that version. It can do anything Java can, but it has to be compiled: Shard AI does that itself when JDK 25 is installed (and fixes
its own compile errors); otherwise it proofreads the code and you build it with
`./gradlew build` or the included GitHub workflow.

### Single-player cheats

Cheating in your own world hurts nobody, so there is a **Single-player cheats**
mode (the switch on the page, or `--cheats`): flying, god mode, one-hit kills,
instant mining, an ore finder, seeing mobs through walls. Shard AI does not make
cheats for playing against other people, and the mode is built so its mods
cannot be used that way:

- The mod is marked client-only, so a dedicated server refuses to load it
  (checked on real 26.3 and 26.2 servers).
- The engine carries a lock. In a cheat mod, nothing at all runs unless the
  game is the player's own single-player world: not on servers they join, and
  not once a world is opened to LAN.
- The lock is set by the app, never by the AI's description, and the flight
  and god-mode actions do not exist outside locked mods.
- With the mode off, a cheat request is declined with a pointer to the switch.
  Typing the mode marker into the idea box does nothing.
- Once a mod is a cheat mod it stays locked through every later change.

Anything aimed at online play (getting around anti-cheat, packet tricks,
duplication exploits) is declined in every mode, and no mod may read your
account session, open its own internet connections or run other programs.

## Code map

```
core/                 runs in both Node and the browser, no dependencies
  engine.js           the loop: write → check → (compile or proofread) → fix
  prompt-instant.js   instructions for instant mods: the mod.json reference
  definition.js       checks mod.json and generates every resource from it
  jar.js              renames the engine classes and packs the .jar
  engine-classes.js   GENERATED: the compiled engine for every version, as base64
  example-instant.js  the worked example mod (also a test fixture)
  prompt.js, knowledge.js, example.js, scaffold.js, wrapper.js
                      Java source mode: instructions, the verified 26.3
                      modding reference, and the Gradle project template
  format.js           the reply format and its parser
  project.js          project model, path rules, static checks
  png.js, zip.js      text pixel grid → PNG, files → zip
  versions.js         the Minecraft versions built for, and the toolchain of each
engine/               the engine's Java source (a Fabric mod, built with Gradle)
  compat/<version>/   the two small classes that differ per Minecraft version
server/               Claude API call, Gradle runner, local web app
bin/shard.js          command line
web/index.html        the site: create, waiting screen, recipes, pixel editor, my mods, guide
scripts/              make-engine.mjs, make-vendor.mjs, make-wrapper.mjs
test/                 node --test
```

## Tests

```bash
npm test
```

The slow tests that compile Java source projects with Gradle are off by default:

```bash
SHARD_TEST_BUILD=1 npm test
```

## Working on the engine

The engine is compiled once per Minecraft version and shipped as class files,
so changing it needs JDK 25:

```bash
node scripts/make-engine.mjs --build
```

```bash
node scripts/make-vendor.mjs
```

The first compiles the engine for every version in `core/versions.js` and packs
the classes into `core/engine-classes.js`. Classes that come out identical for
all versions are stored once. The second copies each version's Fabric API
(Apache-2.0) into `vendor/` so it can be placed inside jars; that folder is not
committed.

The engine source is shared. Where the versions differ (so far: how a velocity
change is sent to players, and the name of the keyboard input type), the code
calls `Compat` / `ClientCompat`, and each version has its own copy of those two
classes in `engine/compat/<version>/`.

The engine, the checker (`core/definition.js`) and the AI's reference
(`core/prompt-instant.js`) must agree on every section, field, action and
condition. `test/fixtures.js` has a mod that uses all of them. To check the
engine for real, build that mod's jar, put it in the `mods` folder of a Fabric
server of that Minecraft version, and start the server with
`-Dshard.selftest=1`: the engine runs every action list once with a stand-in
player and logs `[shard-selftest] ... N action lists run, 0 problems`.

## Adding a Minecraft version

1. Add the version to `TARGETS` in [`core/versions.js`](core/versions.js) and to
   the `FABRIC_API` map in `engine/build.gradle`, with numbers from
   <https://fabricmc.net/develop>.
2. Copy the newest folder in `engine/compat/` to `engine/compat/<version>/`, run
   `node scripts/make-engine.mjs --build` and fix what the compiler reports.
   Keep version differences inside the compat classes.
3. Compare that version's own data files with the templates in
   [`core/definition.js`](core/definition.js) (loot tables, recipes, tags, ore
   features, item models) and add an entry to `DATA_FORMATS` there.
4. Run `node scripts/make-vendor.mjs`, then the self-test above on a server of
   that version, and check that drops, ores and recipes load.
5. To move Java source mode to it as well, set `JAVA_MINECRAFT`, run
   `SHARD_TEST_BUILD=1 npm test`, and update `core/example.js`,
   `core/knowledge.js` and the removed-API list in `core/project.js` where the
   API moved.
6. If the Gradle version changed, regenerate the wrapper:
   `gradle wrapper --gradle-version <version>` in an empty folder, then
   `node scripts/make-wrapper.mjs <that folder>`.
