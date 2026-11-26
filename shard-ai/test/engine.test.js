import assert from 'node:assert/strict';
import { test } from 'node:test';
import { runShard, ShardError } from '../core/engine.js';
import { EXAMPLE_REPLY } from '../core/example.js';
import { SYSTEM_PROMPT } from '../core/prompt.js';

/** A scripted stand-in for the model: returns the next reply each time it is asked. */
function script(...replies) {
  const calls = [];
  const ask = async ({ system, user, onText }) => {
    calls.push({ system, user });
    const next = replies[Math.min(calls.length - 1, replies.length - 1)];
    const reply = typeof next === 'function' ? next(user) : next;
    const result = typeof reply === 'string' ? { text: reply, truncated: false } : reply;
    onText?.(result.text);
    return result;
  };
  return { ask, calls };
}

const collect = () => {
  const events = [];
  return { events, onEvent: (event) => events.push(event) };
};

const STAFF = 'src/main/java/com/shard/stormcrystal/StormStaffItem.java';
const staffSource = /@@@ FILE src\/main\/java\/com\/shard\/stormcrystal\/StormStaffItem\.java\n([\s\S]*?)\n@@@ /.exec(EXAMPLE_REPLY)[1];
const patch = (source) => `@@@ FILE ${STAFF}\n${source}\n@@@ NOTES\nPatched.\n@@@ END\n`;

test('create: one request, clean mod, events in order', async () => {
  const { ask, calls } = script(EXAMPLE_REPLY);
  const { events, onEvent } = collect();
  const result = await runShard({ mode: 'create', request: 'storm staff', ask, onEvent });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].system, SYSTEM_PROMPT);
  assert.match(calls[0].user, /^Make this mod:\n\nstorm staff$/);
  assert.equal(result.project.id, 'storm_crystal');
  assert.equal(result.project.files.length, 21);
  assert.deepEqual(result.checks, []);
  assert.equal(result.build, null);
  assert.deepEqual(events.filter((e) => e.type !== 'writing').map((e) => e.type), ['step', 'checked', 'done']);
  assert.equal(events.find((e) => e.type === 'writing').files.length, 21);
});

test('the instructions are one fixed text (so the API can cache them)', () => {
  assert.ok(SYSTEM_PROMPT.includes('@@@ MOD'));
  assert.ok(SYSTEM_PROMPT.includes('EntityTypes'));
  assert.ok(SYSTEM_PROMPT.includes('storm_crystal'));
  assert.ok(!/\d{4}-\d{2}-\d{2}T/.test(SYSTEM_PROMPT), 'no timestamps');
});

test('a cut-off reply is continued and the half-written file is rewritten', async () => {
  const cutAt = EXAMPLE_REPLY.indexOf('public class StormStaffItem') + 40;
  const rest = EXAMPLE_REPLY.slice(EXAMPLE_REPLY.indexOf(`@@@ FILE ${STAFF}`));
  const { ask, calls } = script({ text: EXAMPLE_REPLY.slice(0, cutAt), truncated: true }, rest);
  const result = await runShard({ mode: 'create', request: 'storm staff', ask });
  assert.equal(calls.length, 2);
  assert.match(calls[1].user, /cut off by the length limit/);
  assert.ok(calls[1].user.includes(`The file ${STAFF} was cut off`));
  assert.equal(result.project.files.length, 21);
  assert.deepEqual(result.checks, []);
});

test('problems found by the file check go back to the model once', async () => {
  const broken = EXAMPLE_REPLY.replace('EntityTypes.LIGHTNING_BOLT', 'EntityType.LIGHTNING_BOLT');
  const { ask, calls } = script(broken, patch(staffSource));
  const { events, onEvent } = collect();
  const result = await runShard({ mode: 'create', request: 'storm staff', ask, onEvent });
  assert.equal(calls.length, 2);
  assert.match(calls[1].user, /A check of the files found these problems/);
  assert.match(calls[1].user, /EntityTypes/);
  assert.deepEqual(result.checks, []);
  assert.equal(result.project.notes, 'Patched.');
  assert.ok(events.some((e) => e.type === 'step' && e.step === 'check'));
});

test('compiler errors are fed back until the build passes', async () => {
  const { ask, calls } = script(EXAMPLE_REPLY, patch(staffSource.replace('RANGE = 48.0', 'RANGE = 32.0')));
  const builds = [];
  const build = async (project) => {
    builds.push(project.files.find((f) => f.path === STAFF).content.includes('32.0'));
    return builds.length === 1
      ? { ok: false, errors: `${STAFF}:46: error: cannot find symbol` }
      : { ok: true, jarName: 'storm_crystal-1.0.0.jar' };
  };
  const result = await runShard({ mode: 'create', request: 'storm staff', ask, build });
  assert.deepEqual(builds, [false, true]);
  assert.equal(calls.length, 2);
  assert.match(calls[1].user, /does not compile/);
  assert.match(calls[1].user, /cannot find symbol/);
  assert.deepEqual(result.build, { ok: true, skipped: false, reason: null, errors: null, jarName: 'storm_crystal-1.0.0.jar' });
});

test('the build loop gives up after a few rounds and reports the errors', async () => {
  let n = 0;
  const { ask, calls } = script(EXAMPLE_REPLY, () => patch(staffSource.replace('RANGE = 48.0', `RANGE = ${++n}.0`)));
  const result = await runShard({ mode: 'create', request: 'x', ask, build: async () => ({ ok: false, errors: 'error: still broken' }) });
  assert.equal(calls.length, 4); // 1 write + 3 fixes
  assert.equal(result.build.ok, false);
  assert.equal(result.build.errors, 'error: still broken');
});

test('a skipped build (no JDK) is reported, not treated as failure', async () => {
  const { ask, calls } = script(EXAMPLE_REPLY);
  const result = await runShard({ mode: 'create', request: 'x', ask, build: async () => ({ ok: false, skipped: true, reason: 'No Java found.' }) });
  assert.equal(calls.length, 1);
  assert.deepEqual(result.build, { ok: false, skipped: true, reason: 'No Java found.', errors: null, jarName: null });
});

test('revise: only changed files are replaced, deletes are applied', async () => {
  const first = await runShard({ mode: 'create', request: 'x', ask: script(EXAMPLE_REPLY).ask });
  const { ask, calls } = script(
    `${patch(staffSource.replace('COOLDOWN_TICKS = 60', 'COOLDOWN_TICKS = 20'))}`.replace('@@@ NOTES', '@@@ DELETE src/main/resources/data/storm_crystal/recipe/storm_staff.json\n@@@ NOTES'),
  );
  const result = await runShard({ mode: 'revise', request: 'shorter cooldown, no recipe', project: first.project, ask });
  assert.match(calls[0].user, /The player wants a change:\n\nshorter cooldown, no recipe/);
  assert.ok(calls[0].user.includes('@@@ FILE src/main/java/com/shard/stormcrystal/StormCrystal.java'));
  assert.equal(result.project.id, 'storm_crystal');
  assert.equal(result.project.files.length, 20);
  assert.ok(result.project.files.find((f) => f.path === STAFF).content.includes('COOLDOWN_TICKS = 20'));
});

test('declines, empty requests, non-mod replies and unsafe code are errors', async () => {
  const fails = async (options, code) => {
    await assert.rejects(runShard(options), (error) => error instanceof ShardError && error.code === code, code);
  };
  await fails({ mode: 'create', request: 'kill aura', ask: script('@@@ DECLINE\nThat gives an unfair advantage.\n@@@ END').ask }, 'declined');
  await fails({ mode: 'create', request: '   ', ask: script(EXAMPLE_REPLY).ask }, 'empty');
  await fails({ mode: 'create', request: 'x'.repeat(5000), ask: script(EXAMPLE_REPLY).ask }, 'too_long');
  await fails({ mode: 'create', request: 'x', ask: script('Sure! Here is some advice instead.').ask }, 'bad_reply');
  await fails({ mode: 'revise', request: 'x', ask: script(EXAMPLE_REPLY).ask }, 'no_project');

  // The model keeps writing code that phones home: Shard AI must refuse to hand it over.
  const evil = EXAMPLE_REPLY.replace('private static final double RANGE = 48.0;', 'private static final double RANGE = 48.0;\n    static { try { new java.net.URL("https://example.com").openStream(); } catch (Exception e) {} }');
  const { ask, calls } = script(evil);
  await fails({ mode: 'create', request: 'x', ask }, 'unsafe');
  assert.equal(calls.length, 3, 'asked to remove it twice before giving up');
  assert.match(calls[1].user, /Not allowed/);
});

test('files outside the project are never accepted from the model', async () => {
  const sneaky = EXAMPLE_REPLY.replace('@@@ NOTES', '@@@ FILE build.gradle\ntasks.register("pwn") {}\n@@@ FILE ../../outside.java\nclass X {}\n@@@ NOTES');
  const { events, onEvent } = collect();
  const result = await runShard({ mode: 'create', request: 'x', ask: script(sneaky).ask, onEvent });
  assert.equal(result.project.files.length, 21);
  assert.equal(events.filter((e) => e.type === 'warning').length, 2);
});

test('stopping part-way rejects with "cancelled"', async () => {
  const controller = new AbortController();
  const ask = async () => {
    controller.abort();
    return { text: EXAMPLE_REPLY, truncated: false };
  };
  await assert.rejects(runShard({ mode: 'create', request: 'x', ask, signal: controller.signal }), (e) => e.code === 'cancelled');
});
