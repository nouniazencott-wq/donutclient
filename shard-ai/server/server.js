#!/usr/bin/env node
// Shard AI's local app: serves the web page and does the work behind it
// (talks to Claude, writes the project, compiles it with Gradle).
//
//   npm start            then open http://localhost:4747
//
// Listens on localhost only. Requests that could spend API credit or write
// files must come from the page this server served (see guard()).

import { createReadStream } from 'node:fs';
import { readFile, stat } from 'node:fs/promises';
import { createServer } from 'node:http';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { runShard, ShardError } from '../core/engine.js';
import { sanitizeModId } from '../core/project.js';
import { DEFAULT_MINECRAFT, JAVA_MINECRAFT, JAVA_TARGET as TARGET, MINECRAFT_VERSIONS, normalizeMinecraft, TARGETS } from '../core/versions.js';
import { buildProject, findJava, saveResult, vendoredFabricApi, vendoredFabricApiPath } from './build.js';
import { createClaudeAsk, DEFAULT_MODEL, hasCredentialsInEnv } from './claude.js';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '..');

const PAGE_HEAD = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"><style>:root{color-scheme:light}body{margin:0;font:14px system-ui,sans-serif}img{max-width:100%}[hidden]{display:none!important}</style></head><body>`;

function send(res, status, body, type = 'application/json; charset=utf-8', extra = {}) {
  const data = typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body);
  res.writeHead(status, { 'content-type': type, 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', ...extra });
  res.end(data);
}

async function readJson(req, limit = 2_000_000) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > limit) throw new ShardError('too_big', 'Request is too large.');
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    throw new ShardError('bad_request', 'Request body is not JSON.');
  }
}

export function createShardServer({
  port = 4747,
  modsDir = process.env.SHARD_MODS_DIR || join(root, 'mods'),
  ask = createClaudeAsk(),
  build = buildProject,
} = {}) {
  let busy = false;
  const allowedHosts = () => new Set([`localhost:${port}`, `127.0.0.1:${port}`, `[::1]:${port}`]);

  // Another website open in the same browser can make requests to localhost.
  // Requiring our own Host, a JSON content type (which forces a CORS
  // preflight we never approve) and a matching Origin keeps those out.
  function guard(req) {
    const host = req.headers.host ?? '';
    if (!allowedHosts().has(host)) return false;
    if (req.method === 'POST') {
      if (!/^application\/json\b/.test(req.headers['content-type'] ?? '')) return false;
      const origin = req.headers.origin;
      if (origin && origin !== `http://${host}`) return false;
    }
    return true;
  }

  async function handleJob(req, res, mode) {
    const body = await readJson(req);
    if (busy) return send(res, 409, { error: 'Shard AI is already making a mod. Wait for it to finish or press Stop.' });
    busy = true;

    const controller = new AbortController();
    res.on('close', () => {
      if (!res.writableEnded) controller.abort();
    });
    res.writeHead(200, { 'content-type': 'application/x-ndjson; charset=utf-8', 'cache-control': 'no-store', 'x-accel-buffering': 'no' });
    const emit = (event) => {
      if (!res.writableEnded && !controller.signal.aborted) res.write(JSON.stringify(event) + '\n');
    };

    try {
      // With a JDK the compiler is the judge; without one, the model proofreads instead.
      const kind = body.kind === 'java' ? 'java' : 'instant';
      const java = await findJava();
      const canBuild = kind === 'java' && java.ok && body.compile !== false;
      const result = await runShard({
        mode,
        request: mode === 'revise' ? body.request : body.idea,
        project: mode === 'revise' ? body.project : null,
        cheats: body.cheats === true,
        kind,
        minecraft: normalizeMinecraft(body.minecraft),
        proofread: !canBuild && body.proofread !== false,
        ask,
        build: canBuild ? (project, options) => build(project, join(modsDir, project.id), options) : null,
        // 'done' is sent below, once the project is safely on disk.
        onEvent: (event) => event.type !== 'done' && emit(event),
        signal: controller.signal,
      });
      if (!canBuild && result.project.kind !== 'instant') {
        const reason = java.version
          ? `Found Java ${java.version}, but Minecraft ${TARGET.minecraft} mods need JDK ${TARGET.java}, so it was not compiled.`
          : `No JDK ${TARGET.java} on this computer, so it was not compiled.`;
        result.build = { ok: false, skipped: true, reason, errors: null, jarName: null };
      }
      await saveResult(result, join(modsDir, result.project.id));
      emit({ type: 'done', ...result });
    } catch (error) {
      if (error instanceof ShardError) emit({ type: 'error', code: error.code, message: error.message });
      else {
        console.error(error);
        emit({ type: 'error', code: 'internal', message: `Something went wrong inside Shard AI: ${error?.message ?? error}` });
      }
    } finally {
      busy = false;
      res.end();
    }
  }

  async function route(req, res) {
    const url = new URL(req.url, 'http://localhost');
    const path = url.pathname;

    if (!guard(req)) return send(res, 403, { error: 'Forbidden' });

    if (req.method === 'GET' && (path === '/' || path === '/index.html')) {
      const page = await readFile(join(root, 'web', 'index.html'), 'utf8');
      return send(res, 200, PAGE_HEAD + page + '</body></html>', 'text/html; charset=utf-8');
    }

    const coreFile = /^\/core\/([a-z-]+\.js)$/.exec(path);
    if (req.method === 'GET' && coreFile) {
      return send(res, 200, await readFile(join(root, 'core', coreFile[1])), 'text/javascript; charset=utf-8');
    }

    const vendored = /^\/vendor\/fabric-api-([0-9.]+)\.b64\.txt$/.exec(path);
    if (req.method === 'GET' && vendored && Object.hasOwn(TARGETS, vendored[1])) {
      const text = await readFile(vendoredFabricApiPath(vendored[1])).catch(() => null);
      return text ? send(res, 200, text, 'text/plain; charset=utf-8', { 'cache-control': 'max-age=86400' }) : send(res, 404, { error: 'Fabric API is not vendored. Run: node scripts/make-vendor.mjs' });
    }

    if (req.method === 'GET' && path === '/api/status') {
      const java = await findJava();
      return send(res, 200, {
        shard: true,
        target: TARGET,
        minecraftVersions: MINECRAFT_VERSIONS,
        defaultMinecraft: DEFAULT_MINECRAFT,
        javaMinecraft: JAVA_MINECRAFT,
        model: process.env.SHARD_MODEL || DEFAULT_MODEL,
        key: hasCredentialsInEnv(),
        java: { ok: java.ok, version: java.version },
        bundlesFabricApi: Boolean(await vendoredFabricApi(DEFAULT_MINECRAFT)),
        modsDir,
      });
    }

    const jar = /^\/api\/jar\/([a-z0-9_]+)$/.exec(path);
    if (req.method === 'GET' && jar && sanitizeModId(jar[1]) === jar[1]) {
      // Instant mods sit next to their project (named after their Minecraft version);
      // compiled Java projects under build/libs.
      const names = [...MINECRAFT_VERSIONS.map((version) => `${jar[1]}-1.0.0-mc${version}.jar`), join('build', 'libs', `${jar[1]}-1.0.0.jar`)];
      let file = null;
      let info = null;
      for (const name of names) {
        file = join(modsDir, jar[1], name);
        info = await stat(file).catch(() => null);
        if (info) break;
      }
      if (!info) return send(res, 404, { error: 'That mod has not been compiled yet.' });
      res.writeHead(200, {
        'content-type': 'application/java-archive',
        'content-length': info.size,
        'content-disposition': `attachment; filename="${basename(file)}"`,
        'cache-control': 'no-store',
      });
      return createReadStream(file).pipe(res);
    }

    if (req.method === 'POST' && path === '/api/make') return handleJob(req, res, 'create');
    if (req.method === 'POST' && path === '/api/revise') return handleJob(req, res, 'revise');

    return send(res, 404, { error: 'Not found' });
  }

  const server = createServer((req, res) => {
    route(req, res).catch((error) => {
      if (res.headersSent) return res.end();
      if (error instanceof ShardError) return send(res, 400, { error: error.message });
      console.error(error);
      send(res, 500, { error: 'Internal error' });
    });
  });

  return {
    server,
    listen: () =>
      new Promise((resolveListen, reject) => {
        server.once('error', reject);
        server.listen(port, '127.0.0.1', () => {
          port = server.address().port;
          resolveListen(port);
        });
      }),
    close: () => new Promise((resolveClose) => server.close(resolveClose)),
  };
}

/** Start the app and print where it is. */
export async function start(options = {}) {
  const app = createShardServer({ port: Number(process.env.PORT) || 4747, ...options });
  const port = await app.listen();
  const java = await findJava();
  console.log(`\n  Shard AI is running:  http://localhost:${port}\n`);
  console.log(`  Target    Minecraft ${MINECRAFT_VERSIONS.join(' and ')} (Fabric)`);
  console.log(`  Claude    ${hasCredentialsInEnv() ? 'API key found' : 'no ANTHROPIC_API_KEY set: mods cannot be made until you set one'}`);
  console.log(`  Mods      ready-to-play .jar files, no Java needed${(await vendoredFabricApi(DEFAULT_MINECRAFT)) ? ', Fabric API included' : ''}`);
  console.log(`  Java mode ${java.ok ? `Java ${java.version} found: source projects are compiled and auto-fixed` : `no JDK ${TARGET.java} found: source projects are written but not compiled`}`);
  console.log('\n  Press Ctrl+C to stop.\n');
  return app;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await start();
}
