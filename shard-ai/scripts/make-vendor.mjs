#!/usr/bin/env node
// Copies Fabric API (Apache-2.0) to vendor/fabric-api-<minecraft>.b64.txt so
// Shard AI can put it inside the mods it makes: then players need nothing but
// the mod itself. One copy per Minecraft version in core/versions.js.
//
//   node scripts/make-vendor.mjs
//
// It looks in the Gradle cache, where building engine/ leaves the jars.
import { existsSync, mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { MINECRAFT_VERSIONS, TARGETS } from '../core/versions.js';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const cache = join(homedir(), '.gradle', 'caches', 'modules-2', 'files-2.1', 'net.fabricmc.fabric-api');

function find(directory, wanted, depth = 0) {
  if (depth > 8 || !existsSync(directory)) return null;
  for (const name of readdirSync(directory)) {
    const path = join(directory, name);
    if (name === wanted) return path;
    if (statSync(path).isDirectory()) {
      const found = find(path, wanted, depth + 1);
      if (found) return found;
    }
  }
  return null;
}

mkdirSync(join(root, 'vendor'), { recursive: true });
let missing = false;
for (const version of MINECRAFT_VERSIONS) {
  const wanted = `fabric-api-${TARGETS[version].fabricApi}.jar`;
  const source = find(cache, wanted);
  if (!source) {
    console.error(`Could not find ${wanted}. Build the engine first: node scripts/make-engine.mjs --build`);
    missing = true;
    continue;
  }
  const bytes = readFileSync(source);
  writeFileSync(join(root, 'vendor', `fabric-api-${version}.b64.txt`), bytes.toString('base64'));
  console.log(`vendor/fabric-api-${version}.b64.txt written from ${wanted} (${bytes.length.toLocaleString('en-US')} bytes)`);
}
if (missing) process.exit(1);
