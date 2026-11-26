# Shard AI

Describe a Minecraft mod in plain words. Shard AI writes the whole mod: Java
code, recipes, loot tables, world generation, even the pixel-art textures, as
a ready-to-build Fabric project for **Minecraft 26.3**.

```
"A storm crystal ore that drops storm shards, and a storm staff
 crafted from them that calls lightning where I look."
                         │
                         ▼
   storm_crystal-1.0.0.jar   ← drop it in your mods folder
```

When a JDK is installed, Shard AI also compiles the mod, reads any compiler
errors, fixes them itself and hands you the finished `.jar`.

## Run it

You need [Node.js 20+](https://nodejs.org) and an Anthropic API key
(create one at <https://platform.claude.com>).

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

Open <http://localhost:4747>, type an idea, press **Make my mod**.

On Windows PowerShell, set the key with `$env:ANTHROPIC_API_KEY = "sk-ant-..."`.

To get compiled `.jar` files, install [JDK 25](https://adoptium.net) as well
(Minecraft 26.x needs it). Without it you still get the complete project and
can build it later with `./gradlew build`, or upload it to GitHub and let the
included workflow build it.

### From the terminal

```bash
node bin/shard.js "a sword that shoots fireballs, 3 second cooldown"
```

```bash
node bin/shard.js change fire_sword "make the fireballs bigger"
```

Mods are written to `shard-ai/mods/<mod_id>/` (change with `--out <dir>`,
skip compiling with `--no-build`).

### Settings

| Variable | Default | What it does |
|---|---|---|
| `ANTHROPIC_API_KEY` | none | Your key. Making a mod spends API credit. |
| `SHARD_MODEL` | `claude-opus-5-5` | Which Claude model writes the mod. |
| `SHARD_EFFORT` | `high` | How hard it thinks: `low`, `medium`, `high`, `xhigh`, `max`. |
| `SHARD_JAVA_HOME` | `JAVA_HOME`, then `java` on PATH | The JDK used to compile mods. |
| `SHARD_MODS_DIR` | `./mods` | Where finished mods are saved. |
| `PORT` | `4747` | Port for the web app. |

A typical mod is one request of roughly 15,000 tokens in and 8,000 to 25,000
out, plus a smaller request for each fix round. The instructions are cached, so
fix rounds are cheap. Refusal fallback is switched on: if the model's safety
filter wrongly declines a harmless idea (say, a TNT cannon), the API retries it
on another model instead of failing.

## What it makes

Good at: items, tools, weapons, armor, food, blocks, ores and their world
generation, recipes, loot, commands, abilities and events, status effects,
enchantments, keybinds, HUD overlays, simple screens, mobs that reuse a vanilla
model, game rules, saved per-player data.

Not possible from text alone: new sounds, new 3D mob models or animations,
structures. For those it builds the closest thing that works and tells you.

It will not make cheats for multiplayer servers (kill aura, x-ray, reach and
the like), and it will not write mods that read your account session, open
their own internet connections or run other programs. That last rule is also
enforced in code: if such a call shows up in what the model wrote, Shard AI
refuses to hand the mod over.

## How it works

1. **Write.** Your idea goes to Claude together with Shard AI's instructions:
   a modding reference for exactly this Minecraft version
   ([`core/knowledge.js`](core/knowledge.js)) and one complete example mod.
   Minecraft's API changes a lot between versions and most tutorials describe
   older ones, so every signature in that reference was taken from the real
   26.3 jars, compiled, and run on a test server.
2. **Check.** The reply is parsed into files and checked without a compiler:
   valid JSON, packages match folders, client code is not in server code, every
   model points at a texture that exists, no APIs that were removed in 26.3.
   Problems go back to Claude to fix.
3. **Compile.** With a JDK present, the project is built with Gradle. Compiler
   errors go back to Claude, up to three rounds.
4. **Hand over.** You get the `.jar`, the full project, and notes on how to
   find and use everything in game.

The build files (`build.gradle`, `fabric.mod.json`, mixin config, Gradle
wrapper) never come from the model. They are generated from a template that is
known to build, and the model can only write inside `src/`.

## Code map

```
core/            runs in both Node and the browser, no dependencies
  engine.js      the write → check → compile → fix loop
  prompt.js      Shard AI's instructions and the messages it sends
  knowledge.js   verified Minecraft 26.3 + Fabric reference
  example.js     the worked example mod (also a test fixture)
  format.js      the reply format and its parser
  project.js     project model, path rules, static checks
  scaffold.js    Gradle + fabric.mod.json + README + GitHub workflow
  png.js         text pixel grid → PNG
  zip.js         project → .zip
  versions.js    the Minecraft / Fabric / Gradle versions it targets
server/
  claude.js      the Claude API call (Anthropic SDK, streaming)
  build.js       writes the project and runs Gradle
  server.js      local web app
bin/shard.js     command line
web/index.html   the app page
test/            node --test
```

## Tests

```bash
npm test
```

The slow test that really builds the example mod with Gradle is off by default:

```bash
SHARD_TEST_BUILD=1 npm test
```

## Moving to a newer Minecraft version

1. Update the numbers in [`core/versions.js`](core/versions.js) from
   <https://fabricmc.net/develop>.
2. Run `SHARD_TEST_BUILD=1 npm test`. If the example mod stops compiling, the
   API moved: fix `core/example.js`, then update the matching lines in
   `core/knowledge.js` and the "removed in this version" list in
   `core/project.js`.
3. If the Gradle version changed, regenerate the wrapper:
   `gradle wrapper --gradle-version <version>` in an empty folder, then
   `node scripts/make-wrapper.mjs <that folder>`.
