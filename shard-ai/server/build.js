// Writes a project to disk and compiles it with Gradle, so Shard AI can read
// real compiler errors and hand you a finished .jar.

import { spawn } from 'node:child_process';
import { chmod, mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildJar, jarName } from '../core/jar.js';
import { buildFiles } from '../core/scaffold.js';
import { JAVA_TARGET as TARGET, minecraftOf, normalizeMinecraft } from '../core/versions.js';

function run(command, args, options = {}) {
  return new Promise((resolvePromise) => {
    let output = '';
    let child;
    try {
      child = spawn(command, args, { ...options, stdio: ['ignore', 'pipe', 'pipe'] });
    } catch (error) {
      resolvePromise({ code: -1, output: String(error) });
      return;
    }
    const onData = (chunk) => {
      const text = chunk.toString();
      output += text;
      options.onOutput?.(text);
    };
    child.stdout.on('data', onData);
    child.stderr.on('data', onData);
    child.on('error', (error) => resolvePromise({ code: -1, output: output + String(error) }));
    child.on('close', (code) => resolvePromise({ code: code ?? -1, output }));
    options.signal?.addEventListener('abort', () => child.kill(), { once: true });
  });
}

let javaCache;

/** Find a JDK new enough to build for the target Minecraft version. */
export async function findJava() {
  if (javaCache) return javaCache;
  const candidates = [];
  if (process.env.SHARD_JAVA_HOME) candidates.push(process.env.SHARD_JAVA_HOME);
  if (process.env.JAVA_HOME) candidates.push(process.env.JAVA_HOME);
  candidates.push(null); // whatever `java` is on PATH

  let seen = null;
  for (const home of candidates) {
    const binary = home ? join(home, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
    const { code, output } = await run(binary, ['-version']);
    if (code !== 0) continue;
    const version = Number(/version "(\d+)/.exec(output)?.[1] ?? 0);
    seen = Math.max(seen ?? 0, version);
    if (version >= TARGET.java) {
      javaCache = { ok: true, version, home };
      return javaCache;
    }
  }
  // Not cached: the person may install a JDK and try again without restarting.
  return { ok: false, version: seen, home: null };
}

/** Replace the project folder's generated files with the current project. */
export async function writeProject(project, directory) {
  const root = resolve(directory);
  await rm(join(root, 'src'), { recursive: true, force: true });
  for (const file of buildFiles(project)) {
    const target = resolve(root, file.path);
    if (target !== root && !target.startsWith(root + sep)) throw new Error(`Refusing to write outside the project: ${file.path}`);
    await mkdir(dirname(target), { recursive: true });
    await writeFile(target, file.data);
    if (file.executable) await chmod(target, 0o755);
  }
  return root;
}

/** Pull the useful part out of a failed Gradle log. */
export function extractErrors(log, projectRoot) {
  const lines = log.split(/\r?\n/).filter((line) => !/^Picked up (JAVA_TOOL_OPTIONS|_JAVA_OPTIONS)/.test(line));
  const strip = (line) => (projectRoot ? line.split(projectRoot + sep).join('').split(projectRoot + '/').join('') : line);
  const out = [];
  const seen = new Set();

  for (let i = 0; i < lines.length; i++) {
    if (!/\.java:\d+: error:/.test(lines[i])) continue;
    const block = [strip(lines[i].trim())];
    for (let j = i + 1; j < Math.min(i + 8, lines.length); j++) {
      if (/\.java:\d+: (error|warning):/.test(lines[j]) || /^\d+ errors?$/.test(lines[j].trim())) break;
      if (lines[j].trim()) block.push(strip(lines[j].replace(/\s+$/, '')));
    }
    const key = block.join('\n');
    if (!seen.has(key)) {
      seen.add(key);
      out.push(key);
    }
  }

  if (out.length === 0) {
    // Not a compile error (bad JSON in fabric.mod.json, dependency trouble...).
    const start = lines.findIndex((line) => line.includes('What went wrong'));
    const end = lines.findIndex((line, index) => index > start && line.startsWith('* Try:'));
    if (start >= 0) out.push(lines.slice(start, end > start ? end : start + 25).map(strip).join('\n').trim());
    else out.push(lines.slice(-40).map(strip).join('\n').trim());
  }

  let text = out.join('\n\n');
  if (text.length > 9000) text = text.slice(0, 9000) + '\n... (more errors not shown)';
  return text;
}

/**
 * Compile the project. Resolves {ok, jar?, errors?, skipped?}.
 * `onProgress` receives short human-readable status lines.
 */
export async function buildProject(project, directory, { onProgress, signal } = {}) {
  const java = await findJava();
  if (!java.ok) {
    return {
      ok: false,
      skipped: true,
      reason: java.version
        ? `Found Java ${java.version}, but Minecraft ${TARGET.minecraft} mods need JDK ${TARGET.java}.`
        : `No Java found. Install JDK ${TARGET.java} (https://adoptium.net) to compile mods here.`,
    };
  }

  const root = await writeProject(project, directory);
  const env = { ...process.env };
  if (java.home) {
    env.JAVA_HOME = java.home;
    env.PATH = join(java.home, 'bin') + (process.platform === 'win32' ? ';' : ':') + env.PATH;
  }

  const windows = process.platform === 'win32';
  const command = windows ? 'cmd.exe' : join(root, 'gradlew');
  const args = [...(windows ? ['/c', 'gradlew.bat'] : []), 'build', '--console=plain', '--warning-mode=none'];

  let lastNote = '';
  const note = (text) => {
    if (text !== lastNote) onProgress?.((lastNote = text));
  };
  note('Starting Gradle (the first build downloads Minecraft and can take a few minutes)');
  const { code, output } = await run(command, args, {
    cwd: root,
    env,
    signal,
    onOutput: (text) => {
      if (/Downloading https:\/\/services\.gradle\.org/.test(text)) note('Downloading Gradle');
      else if (/compileJava|compileClientJava/.test(text)) note('Compiling Java');
      else if (/error:/.test(text)) note('The compiler found problems');
    },
  });

  if (signal?.aborted) return { ok: false, skipped: true, reason: 'Stopped.' };
  if (code !== 0) return { ok: false, errors: extractErrors(output, root) };

  const libs = join(root, 'build', 'libs');
  const jars = (await readdir(libs).catch(() => [])).filter((name) => name.endsWith('.jar') && !name.endsWith('-sources.jar'));
  if (!jars.length) return { ok: false, errors: 'Gradle finished but produced no jar in build/libs.' };
  return { ok: true, jar: join(libs, jars[0]), jarName: jars[0] };
}

export const SAVE_FILE = 'shard-project.json';
const VENDOR = join(dirname(fileURLToPath(import.meta.url)), '..', 'vendor');

/** Where the copy of Fabric API for one Minecraft version is kept (scripts/make-vendor.mjs). */
export const vendoredFabricApiPath = (minecraft) => join(VENDOR, `fabric-api-${normalizeMinecraft(minecraft)}.b64.txt`);

/** Fabric API bytes for bundling into instant mods of one Minecraft version, or null if scripts/make-vendor.mjs has not been run. */
export async function vendoredFabricApi(minecraft) {
  const text = await readFile(vendoredFabricApiPath(minecraft), 'utf8').catch(() => null);
  return text ? new Uint8Array(Buffer.from(text, 'base64')) : null;
}

/**
 * Make sure a finished run is on disk, plus a JSON copy Shard AI can reopen to
 * change the mod later. An instant mod becomes its .jar right here (no Gradle);
 * a Java project is written out unless the build step already did.
 */
export async function saveResult(result, directory) {
  const project = result.project;
  await mkdir(directory, { recursive: true });
  if (project.kind === 'instant') {
    const fabricApi = await vendoredFabricApi(minecraftOf(project));
    // One jar per folder: a mod rebuilt for another Minecraft version replaces the old jar.
    for (const name of await readdir(directory)) {
      if (name.startsWith(`${project.id}-`) && name.endsWith('.jar')) await rm(join(directory, name), { force: true });
    }
    await writeFile(join(directory, jarName(project)), buildJar(project, { fabricApi }));
    await writeFile(join(directory, 'mod.json'), project.files.find((file) => file.path === 'mod.json')?.content ?? '');
    result.build = { ...result.build, bundlesFabricApi: Boolean(fabricApi) };
  } else if (!result.build || result.build.skipped) {
    await writeProject(project, directory);
  }
  await writeFile(join(directory, SAVE_FILE), JSON.stringify(project, null, 2));
  return directory;
}
