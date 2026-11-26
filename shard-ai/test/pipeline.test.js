// The slow, real thing: build the example mod with Gradle against Minecraft.
// Needs a JDK new enough for the target version and internet access; it is
// skipped otherwise. Run with: SHARD_TEST_BUILD=1 npm test
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { EXAMPLE_REPLY } from '../core/example.js';
import { parseReply } from '../core/format.js';
import { applyReply } from '../core/project.js';
import { buildProject, extractErrors, findJava } from '../server/build.js';
import { CHEAT_REPLY } from './fixtures.js';

const java = await findJava();
const enabled = process.env.SHARD_TEST_BUILD === '1' && java.ok;

test('example mod compiles to a jar', { skip: enabled ? false : 'set SHARD_TEST_BUILD=1 with a suitable JDK to run', timeout: 900_000 }, async () => {
  const directory = await mkdtemp(join(tmpdir(), 'shard-build-'));
  try {
    const { project } = applyReply(null, parseReply(EXAMPLE_REPLY));
    const result = await buildProject(project, directory);
    assert.equal(result.ok, true, result.errors);
    assert.equal(result.jarName, 'storm_crystal-1.0.0.jar');
    assert.ok((await readFile(result.jar)).length > 5_000);

    // and a deliberately wrong API call comes back as a readable compiler error
    const broken = { ...project, files: project.files.map((f) => (f.path.endsWith('StormStaffItem.java') ? { ...f, content: f.content.replace('bolt.snapTo(', 'bolt.moveTo(') } : f)) };
    const failed = await buildProject(broken, directory);
    assert.equal(failed.ok, false);
    assert.match(failed.errors, /StormStaffItem\.java:\d+: error: cannot find symbol/);
    assert.ok(!failed.errors.includes(directory), 'paths are made relative');
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
});

test('cheat mod compiles together with its generated single-player lock', { skip: enabled ? false : 'set SHARD_TEST_BUILD=1 with a suitable JDK to run', timeout: 900_000 }, async () => {
  const directory = await mkdtemp(join(tmpdir(), 'shard-cheat-'));
  try {
    const { project } = applyReply(null, parseReply(CHEAT_REPLY), { cheats: true });
    const result = await buildProject(project, directory);
    assert.equal(result.ok, true, result.errors);
    assert.equal(result.jarName, 'sky_walker-1.0.0.jar');
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
});

test('compiler output is trimmed to the errors', () => {
  const log = [
    'Picked up JAVA_TOOL_OPTIONS: -Dfoo',
    '> Task :compileJava',
    '/tmp/p/src/main/java/a/B.java:12: error: cannot find symbol',
    '        foo.bar();',
    '           ^',
    '  symbol:   method bar()',
    '  location: variable foo of type Foo',
    '/tmp/p/src/main/java/a/C.java:3: error: package x does not exist',
    'import x.Y;',
    '        ^',
    '2 errors',
    'FAILURE: Build failed with an exception.',
  ].join('\n');
  const errors = extractErrors(log, '/tmp/p');
  assert.ok(errors.startsWith('src/main/java/a/B.java:12: error: cannot find symbol'));
  assert.ok(errors.includes('symbol:   method bar()'));
  assert.ok(errors.includes('src/main/java/a/C.java:3: error: package x does not exist'));
  assert.ok(!errors.includes('Picked up') && !errors.includes('2 errors') && !errors.includes('/tmp/p'));
  assert.match(extractErrors('noise\n* What went wrong:\nExecution failed for task :x\n> boom\n* Try:\n> more', '/tmp/p'), /What went wrong:\nExecution failed[\s\S]*boom$/);
});
