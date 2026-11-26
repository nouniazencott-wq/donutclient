// Builds the finished .jar of an instant mod, in the browser or in Node, with
// no Java compiler: the pre-compiled engine classes (renamed into the mod's own
// package), the mod description, and every generated resource and texture.

import { deriveResources, parseDefinition } from './definition.js';
import { ENGINE_CLASSES, ENGINE_PACKAGE, ENGINE_VERSION_CLASSES } from './engine-classes.js';
import { textureToPng } from './png.js';
import { ShardError } from './project.js';
import { targetFor } from './versions.js';
import { createZip } from './zip.js';

const encoder = new TextEncoder();

function fromBase64(text) {
  const binary = atob(text);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function replaceBytes(bytes, replacements) {
  // Names in class files are ASCII here, so a byte-for-character view is exact.
  let text = '';
  for (let i = 0; i < bytes.length; i++) text += String.fromCharCode(bytes[i]);
  let changed = false;
  for (const [from, to] of replacements) {
    if (text.includes(from)) {
      text = text.split(from).join(to);
      changed = true;
    }
  }
  if (!changed) return bytes;
  const out = new Uint8Array(text.length);
  for (let i = 0; i < text.length; i++) out[i] = text.charCodeAt(i);
  return out;
}

/**
 * Rename a package inside a compiled class. Every name a class refers to lives
 * in its constant pool as a length-prefixed string, and the rest of the file
 * points at those strings by index. So rewriting the strings (and their length
 * prefixes) is enough; no bytecode has to change.
 */
export function relocateClass(bytes, replacements) {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (view.getUint32(0) !== 0xcafebabe) throw new Error('not a class file');
  const count = view.getUint16(8);
  const parts = [bytes.subarray(0, 10)];
  let offset = 10;
  for (let index = 1; index < count; index++) {
    const tag = bytes[offset];
    if (tag === 1) {
      const length = view.getUint16(offset + 1);
      const text = replaceBytes(bytes.subarray(offset + 3, offset + 3 + length), replacements);
      if (text.length > 0xffff) throw new Error('constant too long after renaming');
      parts.push(Uint8Array.of(1, text.length >> 8, text.length & 0xff), text);
      offset += 3 + length;
      continue;
    }
    const size = { 3: 5, 4: 5, 5: 9, 6: 9, 7: 3, 8: 3, 9: 5, 10: 5, 11: 5, 12: 5, 15: 4, 16: 3, 17: 5, 18: 5, 19: 3, 20: 3 }[tag];
    if (!size) throw new Error(`unknown constant tag ${tag}`);
    parts.push(bytes.subarray(offset, offset + size));
    offset += size;
    if (tag === 5 || tag === 6) index++; // long and double take two slots
  }
  parts.push(bytes.subarray(offset));
  const out = new Uint8Array(parts.reduce((total, part) => total + part.length, 0));
  let position = 0;
  for (const part of parts) {
    out.set(part, position);
    position += part.length;
  }
  return out;
}

/** The file name says which Minecraft the jar is for: a jar only loads on the version it was built for. */
export const jarName = (project) => `${project.id}-1.0.0-mc${targetFor(project).minecraft}.jar`;

/** The compiled engine for one Minecraft version: the shared classes plus that version's own. */
export function engineClasses(minecraft) {
  const own = ENGINE_VERSION_CLASSES[minecraft];
  if (!own) throw new ShardError('bad_project', `Shard AI has no engine for Minecraft ${minecraft}.`);
  return [...ENGINE_CLASSES, ...own];
}

function definitionOf(project) {
  const file = project.files.find((entry) => entry.path === 'mod.json');
  const { def, error } = file ? parseDefinition(file.content) : { error: 'This mod has no mod.json.' };
  if (error) throw new ShardError('bad_project', error);
  return def;
}

/** The text and image resources of an instant mod, at their paths inside the jar. */
export function jarResources(project) {
  const files = deriveResources(project, definitionOf(project));
  for (const file of project.files) {
    if (file.kind !== 'texture') continue;
    const texture = textureToPng(file.content);
    if (!texture) continue;
    const path = file.path === 'icon.png' ? `assets/${project.id}/icon.png` : `assets/${project.id}/${file.path}`;
    files.push({ path, data: texture.png });
  }
  return files;
}

/**
 * Every entry of the finished jar.
 * @param {object} project   an instant project; project.minecraft picks the version it is built for
 * @param {{fabricApi?: Uint8Array}} [options]  bundle Fabric API inside the jar. It must be the
 *        Fabric API build for the project's Minecraft version (versions.js).
 */
export function jarEntries(project, { fabricApi = null } = {}) {
  const version = targetFor(project);
  const nested = `META-INF/jars/fabric-api-${version.fabricApi}.jar`;
  const target = `shardmods/${project.id}`;
  const replacements = [
    [ENGINE_PACKAGE, target],
    [ENGINE_PACKAGE.replace(/\//g, '.'), target.replace(/\//g, '.')],
  ];
  const entries = [{ path: 'META-INF/MANIFEST.MF', data: 'Manifest-Version: 1.0\r\nCreated-By: Shard AI\r\n\r\n' }];
  for (const file of jarResources(project)) {
    if (file.path === 'fabric.mod.json' && fabricApi) {
      const mod = JSON.parse(file.data);
      mod.jars = [{ file: nested }];
      entries.push({ path: file.path, data: JSON.stringify(mod, null, 2) + '\n' });
    } else {
      entries.push(file);
    }
  }
  if (fabricApi) entries.push({ path: nested, data: fabricApi });
  for (const compiled of engineClasses(version.minecraft)) {
    entries.push({ path: compiled.path.replace(ENGINE_PACKAGE, target), data: relocateClass(fromBase64(compiled.data), replacements) });
  }
  return entries;
}

/** The finished mod: bytes of a .jar ready for the mods folder. */
export function buildJar(project, options) {
  return createZip(jarEntries(project, options));
}

/** A zip around the jar, for places that may only save .zip files. */
export function buildJarBundle(project, options) {
  const name = jarName(project);
  const lock = project.cheats ? '\nThis is a single-player cheat mod. It switches itself off on multiplayer\nservers and when a world is opened to LAN.\n' : '';
  const bundled = options?.fabricApi ? 'Fabric API is already inside the .jar, so you do not need to download it.' : 'You also need the Fabric API mod in the same folder.';
  const readme = `${project.name}
${'='.repeat(project.name.length)}

${project.description}
${lock}
HOW TO PLAY

1. You need Minecraft ${targetFor(project).minecraft} with Fabric Loader installed
   (the Fabric profile in your launcher). This jar only works on that
   Minecraft version.
2. Put ${name} into your "mods" folder:
     Windows:  %appdata%\\.minecraft\\mods
     Mac:      ~/Library/Application Support/minecraft/mods
     Linux:    ~/.minecraft/mods
   ${bundled}
3. Start Minecraft with the Fabric profile.

${project.notes ? `WHAT IT DOES\n\n${project.notes.replace(/\*\*/g, '')}\n\n` : ''}Made with Shard AI.
`;
  return createZip([
    { path: name, data: buildJar(project, options) },
    { path: 'HOW TO PLAY.txt', data: encoder.encode(readme.replace(/\n/g, '\r\n')) },
    // Lets Shard AI reopen this exact mod later (My mods > Open a saved mod).
    { path: 'shard-project.json', data: JSON.stringify(project, null, 2) + '\n' },
  ]);
}
