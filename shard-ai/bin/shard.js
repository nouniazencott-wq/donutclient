#!/usr/bin/env node
// Shard AI on the command line.
//
//   shard "a sword that shoots fireballs"          make a mod
//   shard change <mod_id> "make it purple"         change a mod you made
//   shard rebuild <mod_id> --mc 26.2               the same mod as a .jar for another Minecraft version
//   shard serve                                    open the web app
//
// Mods are written to ./mods/<mod_id>/ (override with --out <dir>).

import { readFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { runShard, ShardError } from '../core/engine.js';
import { lint, normalizeProject, sanitizeModId } from '../core/project.js';
import { DEFAULT_MINECRAFT, JAVA_MINECRAFT, MINECRAFT_VERSIONS, TARGET, TARGETS } from '../core/versions.js';
import { jarName } from '../core/jar.js';
import { buildProject, SAVE_FILE, saveResult } from '../server/build.js';
import { createClaudeAsk } from '../server/claude.js';


const HELP = `Shard AI: describe a Minecraft mod, get the mod.  (Minecraft ${MINECRAFT_VERSIONS.join(' or ')}, Fabric)

  shard "<your mod idea>"               make a new mod
  shard change <mod_id> "<request>"     change a mod you made earlier
  shard rebuild <mod_id> --mc <version> the same mod as a .jar for another Minecraft version (no AI needed)
  shard serve                           start the web app (http://localhost:4747)

Options
  --out <dir>     where mods are written (default: ./mods)
  --mc <version>  the Minecraft version to build for: ${MINECRAFT_VERSIONS.join(' or ')} (default: ${DEFAULT_MINECRAFT}).
                  With "change" it rebuilds that mod for the version you give.
  --java          write a full Java source project instead of an instant .jar
                  (source projects are always for Minecraft ${JAVA_MINECRAFT})
  --no-build      with --java: skip compiling (you still get the full project)
  --cheats        make a single-player cheat mod (locked to your own worlds)

Needs ANTHROPIC_API_KEY. You get a ready-to-play .jar and no Java is needed.
Only --java projects are compiled, which needs JDK ${TARGET.java}.`;

function parseArgs(argv) {
  const options = { out: process.env.SHARD_MODS_DIR || join(process.cwd(), 'mods'), build: true, words: [] };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--out') options.out = resolve(argv[++i] ?? '');
    else if (arg === '--mc' || arg === '--minecraft') options.minecraft = String(argv[++i] ?? '').trim();
    else if (arg === '--no-build') options.build = false;
    else if (arg === '--cheats') options.cheats = true;
    else if (arg === '--java') options.java = true;
    else if (arg === '-h' || arg === '--help') options.help = true;
    else options.words.push(arg);
  }
  return options;
}

const tty = process.stdout.isTTY;
const dim = (text) => (tty ? `\x1b[2m${text}\x1b[0m` : text);
const bold = (text) => (tty ? `\x1b[1m${text}\x1b[0m` : text);
const cyan = (text) => (tty ? `\x1b[36m${text}\x1b[0m` : text);

function reporter() {
  let shown = 0;
  return (event) => {
    if (event.type === 'step') {
      console.log(`\n${cyan('◆')} ${event.message}`);
      for (const problem of event.problems ?? []) {
        for (const line of String(problem).split('\n').slice(0, 12)) console.log(dim(`    ${line}`));
      }
      shown = 0;
    } else if (event.type === 'writing') {
      for (const file of event.files.slice(shown)) console.log(dim(`    ${file}`));
      shown = event.files.length;
    } else if (event.type === 'build_progress') {
      console.log(dim(`    ${event.message}`));
    } else if (event.type === 'warning') {
      console.log(`  ! ${event.message}`);
    }
  };
}

async function main() {
  const options = parseArgs(process.argv.slice(2));
  const [command, ...rest] = options.words;

  if (options.help || !command) {
    console.log(HELP);
    return;
  }

  if (options.minecraft !== undefined && !Object.hasOwn(TARGETS, options.minecraft)) {
    throw new ShardError('usage', `Shard AI builds for Minecraft ${MINECRAFT_VERSIONS.join(' or ')}, not "${options.minecraft}".`);
  }
  if (options.java && options.minecraft && options.minecraft !== JAVA_MINECRAFT) {
    throw new ShardError('usage', `Java source projects are only made for Minecraft ${JAVA_MINECRAFT}. Leave out --java to get a ready .jar for ${options.minecraft}.`);
  }

  if (command === 'serve') {
    const { start } = await import('../server/server.js');
    await start({ modsDir: options.out });
    return;
  }

  if (command === 'rebuild') {
    const id = sanitizeModId(rest[0]);
    if (!id || !options.minecraft) throw new ShardError('usage', `Usage: shard rebuild <mod_id> --mc <${MINECRAFT_VERSIONS.join('|')}>`);
    const saved = await readFile(join(options.out, id, SAVE_FILE), 'utf8').catch(() => null);
    if (!saved) throw new ShardError('not_found', `No mod "${id}" in ${options.out}.`);
    const rebuilt = normalizeProject({ ...JSON.parse(saved), minecraft: options.minecraft });
    if (rebuilt.kind !== 'instant') throw new ShardError('usage', `"${id}" is a Java source project, and those are only made for Minecraft ${JAVA_MINECRAFT}.`);
    const report = lint(rebuilt);
    if (report.errors.length || report.safety.length || report.needsCheatMode) throw new ShardError('bad_project', `"${id}" does not pass Shard AI's checks, so it was not rebuilt:\n${[...report.safety, ...report.errors].join('\n')}`);
    const result = { project: rebuilt, checks: [], build: { ok: true, instant: true } };
    const directory = await saveResult(result, join(options.out, id));
    console.log(`${bold('Mod jar')}  ${join(directory, jarName(rebuilt))}  ${dim(`for Minecraft ${rebuilt.minecraft}`)}`);
    return;
  }

  let mode = 'create';
  let request = [command, ...rest].join(' ');
  let project = null;

  if (command === 'change') {
    const id = sanitizeModId(rest[0]);
    request = rest.slice(1).join(' ');
    if (!id || !request) throw new ShardError('usage', 'Usage: shard change <mod_id> "<what to change>"');
    const saved = await readFile(join(options.out, id, SAVE_FILE), 'utf8').catch(() => null);
    if (!saved) throw new ShardError('not_found', `No mod "${id}" in ${options.out}. Mods made by Shard AI have a ${SAVE_FILE} inside their folder.`);
    project = JSON.parse(saved);
    // The description of an instant mod is the same for every version, so it can simply be rebuilt for another.
    if (options.minecraft && project.kind === 'instant') project.minecraft = options.minecraft;
    mode = 'revise';
  }

  let tokens = { input: 0, output: 0 };
  const ask = createClaudeAsk({
    onUsage: (usage) => {
      tokens.input += (usage.input_tokens ?? 0) + (usage.cache_read_input_tokens ?? 0) + (usage.cache_creation_input_tokens ?? 0);
      tokens.output += usage.output_tokens ?? 0;
    },
  });

  const controller = new AbortController();
  process.once('SIGINT', () => controller.abort());

  const result = await runShard({
    mode,
    request,
    project,
    cheats: options.cheats === true,
    kind: options.java ? 'java' : 'instant',
    minecraft: options.minecraft,
    proofread: !options.build,
    ask,
    build: options.build ? (current, buildOptions) => buildProject(current, join(options.out, current.id), buildOptions) : null,
    onEvent: reporter(),
    signal: controller.signal,
  });

  const directory = await saveResult(result, join(options.out, result.project.id));

  console.log(`\n${bold(result.project.name)}  ${dim(`${result.project.id}, for Minecraft ${result.project.minecraft}`)}`);
  if (result.project.cheats) console.log('Single-player only: its cheats switch off on servers and LAN worlds.');
  console.log(result.project.description);
  if (result.project.notes) console.log(`\n${result.project.notes}`);
  console.log(`\n${bold('Project')}  ${directory}`);
  if (result.build?.ok && result.build.instant) {
    console.log(`${bold('Mod jar')}  ${join(directory, result.build.jarName)}`);
    console.log(dim(result.build.bundlesFabricApi ? '         Put it in .minecraft/mods. Fabric API is already inside.' : '         Put it in .minecraft/mods together with Fabric API.'));
  } else if (result.build?.ok) {
    console.log(`${bold('Mod jar')}  ${join(directory, 'build', 'libs', result.build.jarName)}`);
    console.log(dim('         Put it in .minecraft/mods together with Fabric API.'));
  } else if (result.build?.skipped) {
    console.log(`${bold('Not compiled')}  ${result.build.reason}`);
    console.log(dim('         Build it later with ./gradlew build inside the project folder.'));
  } else if (result.build) {
    console.log(`${bold('Still has compile errors')} after several fix attempts:\n`);
    console.log(dim(result.build.errors));
    console.log(`\nTry: shard change ${result.project.id} "fix the compile errors"`);
    process.exitCode = 2;
  }
  if (result.checks.length) {
    console.log(`\n${bold('Worth a look')}`);
    for (const check of result.checks) console.log(`  - ${check}`);
  }
  console.log(dim(`\n${tokens.input.toLocaleString()} tokens in, ${tokens.output.toLocaleString()} out`));
}

main().catch((error) => {
  if (error instanceof ShardError) {
    if (error.code !== 'cancelled') console.error(`\n${error.message}`);
  } else {
    console.error(error);
  }
  process.exitCode = 1;
});
