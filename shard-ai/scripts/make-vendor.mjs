#!/usr/bin/env node
// Copies Fabric API (Apache-2.0) to vendor/fabric-api.b64.txt so Shard AI can put
// it inside the mods it makes: then players need nothing but the mod itself.
//
//   node scripts/make-vendor.mjs [path/to/fabric-api-<version>.jar]
//
// Without a path it looks in the Gradle cache, where building engine/ leaves it.
import { existsSync, mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { TARGET } from '../core/versions.js';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const wanted = `fabric-api-${TARGET.fabricApi}.jar`;

function find(directory, depth = 0) {
  if (depth > 8 || !existsSync(directory)) return null;
  for (const name of readdirSync(directory)) {
    const path = join(directory, name);
    if (name === wanted) return path;
    if (statSync(path).isDirectory()) {
      const found = find(path, depth + 1);
      if (found) return found;
    }
  }
  return null;
}

const source = process.argv[2] ?? find(join(homedir(), '.gradle', 'caches', 'modules-2', 'files-2.1', 'net.fabricmc.fabric-api'));
if (!source || !existsSync(source)) {
  console.error(`Could not find ${wanted}. Build engine/ first (./gradlew compileJava) or pass the path to the jar.`);
  process.exit(1);
}
mkdirSync(join(root, 'vendor'), { recursive: true });
const bytes = readFileSync(source);
writeFileSync(join(root, 'vendor', 'fabric-api.b64.txt'), bytes.toString('base64'));
console.log(`vendor/fabric-api.b64.txt written from ${wanted} (${bytes.length.toLocaleString('en-US')} bytes)`);
