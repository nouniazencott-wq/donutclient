import assert from 'node:assert/strict';
import { test } from 'node:test';
import { lintInstant, parseDefinition, validateDefinition } from '../core/definition.js';
import { runShard, ShardError } from '../core/engine.js';
import { ENGINE_CLASSES, ENGINE_PACKAGE, ENGINE_VERSION_CLASSES } from '../core/engine-classes.js';
import { INSTANT_EXAMPLE_REPLY } from '../core/example-instant.js';
import { EXAMPLE_REPLY } from '../core/example.js';
import { parseReply } from '../core/format.js';
import { buildJar, buildJarBundle, engineClasses, jarEntries, jarName, relocateClass } from '../core/jar.js';
import { applyReply, lint, normalizeProject, sanitizePath } from '../core/project.js';
import { systemPromptFor } from '../core/prompt.js';
import { DEFAULT_MINECRAFT, JAVA_MINECRAFT, MINECRAFT_VERSIONS, TARGET, TARGETS } from '../core/versions.js';
import { KITCHEN_DEFINITION, KITCHEN_REPLY } from './fixtures.js';

const instant = (reply, options = {}) => applyReply(null, parseReply(reply), { kind: 'instant', ...options }).project;
const example = () => instant(INSTANT_EXAMPLE_REPLY);
const withDefinition = (project, change) => {
  const def = JSON.parse(project.files.find((f) => f.path === 'mod.json').content);
  change(def);
  return { ...project, files: project.files.map((f) => (f.path === 'mod.json' ? { ...f, content: JSON.stringify(def) } : f)) };
};
const decoder = new TextDecoder();
const entriesOf = (project, options) => new Map(jarEntries(project, options).map((entry) => [entry.path, entry.data]));
const text = (data) => (typeof data === 'string' ? data : decoder.decode(data));

/** Read the stored entries of a zip made by createZip. */
function unzip(bytes) {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const end = bytes.length - 22;
  let offset = view.getUint32(end + 16, true);
  const files = new Map();
  for (let i = 0; i < view.getUint16(end + 10, true); i++) {
    const nameLength = view.getUint16(offset + 28, true);
    const local = view.getUint32(offset + 42, true);
    const size = view.getUint32(offset + 24, true);
    const name = decoder.decode(bytes.subarray(offset + 46, offset + 46 + nameLength));
    files.set(name, bytes.subarray(local + 30 + nameLength, local + 30 + nameLength + size));
    offset += 46 + nameLength;
  }
  return files;
}

/** Walk a class file's constant pool: returns its strings and its own class name. */
function readClass(bytes) {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  assert.equal(view.getUint32(0), 0xcafebabe);
  const count = view.getUint16(8);
  const strings = new Map();
  const classes = new Map();
  let offset = 10;
  for (let index = 1; index < count; index++) {
    const tag = bytes[offset];
    if (tag === 1) {
      const length = view.getUint16(offset + 1);
      strings.set(index, decoder.decode(bytes.subarray(offset + 3, offset + 3 + length)));
      offset += 3 + length;
    } else {
      if (tag === 7) classes.set(index, view.getUint16(offset + 1));
      const size = { 3: 5, 4: 5, 5: 9, 6: 9, 7: 3, 8: 3, 9: 5, 10: 5, 11: 5, 12: 5, 15: 4, 16: 3, 17: 5, 18: 5, 19: 3, 20: 3 }[tag];
      assert.ok(size, `known constant tag ${tag}`);
      offset += size;
      if (tag === 5 || tag === 6) index++;
    }
  }
  const thisClass = view.getUint16(offset + 2);
  return { name: strings.get(classes.get(thisClass)), strings: [...strings.values()], restLength: bytes.length - offset };
}

test('instant paths: one description, textures, nothing else', () => {
  assert.equal(sanitizePath('mod.json', 'text', 'instant'), 'mod.json');
  assert.equal(sanitizePath('textures/item/storm_shard.png', 'texture', 'instant'), 'textures/item/storm_shard.png');
  assert.equal(sanitizePath('icon.png', 'texture', 'instant'), 'icon.png');
  for (const [path, kind] of [['src/main/java/A.java', 'text'], ['fabric.mod.json', 'text'], ['shard_mod.json', 'text'], ['textures/item/../../x.png', 'texture'],
    ['textures/entity/x.png', 'texture'], ['mod.json', 'texture'], ['textures/item/a.png', 'text'], ['shardmods/x/ShardEngine.class', 'text'], ['META-INF/MANIFEST.MF', 'text']]) {
    assert.equal(sanitizePath(path, kind, 'instant'), null, path);
  }
  // a Java reply handed to an instant project keeps nothing
  assert.equal(applyReply(null, parseReply(EXAMPLE_REPLY), { kind: 'instant' }).project.files.length, 0);
});

test('instant example: clean, and every resource is generated from the description', () => {
  const project = example();
  assert.equal(project.kind, 'instant');
  assert.deepEqual(lint(project), { errors: [], safety: [], needsCheatMode: false });
  const jar = entriesOf(project);
  const json = (path) => JSON.parse(text(jar.get(path)));

  const mod = json('fabric.mod.json');
  assert.equal(mod.id, 'storm_crystal');
  assert.deepEqual(mod.entrypoints, { main: ['shardmods.storm_crystal.ShardEngine'], client: ['shardmods.storm_crystal.ShardEngineClient'] });
  assert.equal(mod.environment, '*');
  assert.equal(mod.depends.minecraft, `~${TARGET.minecraft}`);
  assert.equal(mod.icon, 'assets/storm_crystal/icon.png');

  const def = json('shard_mod.json');
  assert.equal(def.single_player_only, false);
  assert.equal(def.items[1].on_use[0].action, 'lightning');

  assert.deepEqual(json('assets/storm_crystal/lang/en_us.json'), {
    'itemGroup.storm_crystal.main': 'Storm Crystal',
    'key.category.storm_crystal.main': 'Storm Crystal',
    'item.storm_crystal.storm_shard': 'Storm Shard',
    'item.storm_crystal.storm_staff': 'Storm Staff',
    'block.storm_crystal.storm_ore': 'Storm Ore',
  });
  assert.equal(json('assets/storm_crystal/models/item/storm_staff.json').parent, 'minecraft:item/handheld');
  assert.equal(json('assets/storm_crystal/models/item/storm_shard.json').parent, 'minecraft:item/generated');
  assert.deepEqual(json('assets/storm_crystal/models/block/storm_ore.json'), { parent: 'minecraft:block/cube_all', textures: { all: 'storm_crystal:block/storm_ore' } });
  assert.deepEqual(json('assets/storm_crystal/items/storm_ore.json'), { model: { type: 'minecraft:model', model: 'storm_crystal:block/storm_ore' } });
  assert.deepEqual(json('data/minecraft/tags/block/mineable/pickaxe.json'), { values: ['storm_crystal:storm_ore'] });
  assert.deepEqual(json('data/minecraft/tags/block/needs_iron_tool.json'), { values: ['storm_crystal:storm_ore'] });

  const loot = json('data/storm_crystal/loot_table/blocks/storm_ore.json');
  assert.equal(loot.pools[0].entries[0].children[0].condition, 'minecraft:tool/can_silk_touch');
  assert.equal(loot.pools[0].entries[0].children[1].name, 'storm_crystal:storm_shard');
  assert.ok(!JSON.stringify(loot).includes('"functions"'), '26.3 loot format');

  assert.deepEqual(json('data/storm_crystal/recipe/storm_staff_0.json'), {
    type: 'minecraft:crafting_shaped', category: 'misc', key: { S: 'storm_crystal:storm_shard', '/': 'minecraft:stick' }, pattern: [' SS', ' /S', '/  '], result: { id: 'storm_crystal:storm_staff' },
  });
  assert.equal(json('data/storm_crystal/worldgen/feature/ore_0.json').targets[0].state, 'storm_crystal:storm_ore');
  assert.equal(json('data/storm_crystal/worldgen/placed_feature/ore_0.json').feature, 'storm_crystal:ore_0');
  assert.deepEqual([...jar.get('assets/storm_crystal/textures/item/storm_shard.png').subarray(1, 4)], [0x50, 0x4e, 0x47]);
  assert.ok(jar.has('assets/storm_crystal/icon.png'));
});

test('the test mod that uses every engine feature passes the checker', () => {
  const project = instant(KITCHEN_REPLY);
  assert.deepEqual(lint(project), { errors: [], safety: [], needsCheatMode: false });
  const jar = entriesOf(project);
  const json = (path) => JSON.parse(text(jar.get(path)));
  assert.equal(json('assets/engine_test/models/block/layer_log.json').parent, 'minecraft:block/cube_bottom_top');
  assert.ok(!jar.has('data/engine_test/loot_table/blocks/ghost_block.json'), '"drops": "nothing" writes no loot table');
  assert.deepEqual(json('data/engine_test/tags/item/repairs_ruby.json'), { values: ['engine_test:ruby'] });
  assert.deepEqual(json('data/minecraft/tags/item/swords.json'), { values: ['engine_test:ruby_sword'] });
  assert.deepEqual(json('data/minecraft/tags/item/foot_armor.json'), { values: ['engine_test:ruby_boots'] });
  assert.equal(json('assets/engine_test/lang/en_us.json')['item.engine_test.guard_spawn_egg'], 'Guard Spawn Egg');
  assert.equal(json('assets/engine_test/lang/en_us.json')['key.engine_test.dash'], 'Dash');
  assert.ok(!jar.has('assets/engine_test/items/boomer_spawn_egg.json'), '"egg": false');
  assert.equal(json('data/engine_test/loot_table/entities/guard.json').pools.length, 2);
  assert.equal(json('data/engine_test/worldgen/feature/ore_1.json').targets[0].target.tag, 'minecraft:base_stone_nether');
  assert.ok(jar.has('data/engine_test/recipe/ruby_5_blasting.json'), 'own ores also get a blasting recipe');
  assert.ok(!jar.has('data/engine_test/recipe/leather_6_blasting.json'));
  assert.equal(json('data/engine_test/recipe/layer_log_2.json').key.P, '#minecraft:planks');
});

test('checker: mistakes come back as instructions the model can act on', () => {
  const texturePaths = new Set(['textures/item/a_sword.png']);
  const problems = (def, options = {}) => validateDefinition(def, { texturePaths, ...options });
  const has = (report, fragment) => assert.ok(report.errors.some((e) => e.includes(fragment)), `expected "${fragment}" in\n${report.errors.join('\n')}`);
  const sword = { id: 'a_sword', name: 'A Sword', type: 'sword' };

  assert.deepEqual(problems({ items: [sword] }), { errors: [], needsCheatMode: false });
  has(problems({}), 'describes nothing');
  has(problems({ item: [] , items: [sword] }), 'unknown section "item"');
  has(problems({ items: [{ ...sword, id: 'Bad Id' }] }), 'lowercase snake_case');
  has(problems({ items: [sword, sword] }), 'used twice');
  has(problems({ items: [{ ...sword, type: 'gun' }] }), 'unknown type "gun"');
  has(problems({ items: [{ ...sword, name: '' }] }), 'needs a "name"');
  has(problems({ items: [{ ...sword, material: 'unobtainium' }] }), 'tool material "unobtainium"');
  has(problems({ items: [sword, { id: 'gem', name: 'Gem' }] }), '@@@ TEXTURE textures/item/gem.png');
  has(problems({ items: [{ ...sword, on_use: [{ action: 'teleprot' }] }] }), 'unknown action "teleprot"');
  has(problems({ items: [{ ...sword, on_use: [{ action: 'give' }] }] }), '"give" needs "item"');
  has(problems({ items: [{ ...sword, on_use: [{ action: 'if', condition: { flying: true }, then: [] }] }] }), 'unknown condition "flying"');
  has(problems({ items: [{ ...sword, on_use: [{ action: 'nearby', each: [{ action: 'nope' }] }] }] }), 'on_use[0].each[0]');
  has(problems({ items: [{ ...sword, on_use: [{ action: 'command', run: '/op Steve' }] }] }), 'not something a mod should run');
  has(problems({ items: [sword], blocks: [{ id: 'rock', name: 'Rock', tool: 'drill' }] }), '"tool" is pickaxe');
  has(problems({ items: [sword], blocks: [{ id: 'rock', name: 'Rock' }] }), '@@@ TEXTURE textures/block/rock.png');
  has(problems({ items: [sword], mobs: [{ id: 'bob', name: 'Bob', like: 'dragon' }] }), '"like" must be one of');
  has(problems({ items: [sword], recipes: [{ shaped: ['AB', 'A'], key: { A: 'a_sword' }, result: 'a_sword' }] }), 'same width');
  has(problems({ items: [sword], recipes: [{ shaped: ['AB'], key: { A: 'a_sword' }, result: 'a_sword' }] }), 'symbol "B"');
  has(problems({ items: [sword], recipes: [{ shapeless: ['a_sword'], result: 'stick' }] }), 'minecraft:stick');
  has(problems({ items: [sword], ores: [{ block: 'a_sword' }] }), "one of this mod's blocks");
  has(problems({ items: [sword], commands: [{ name: 'give', do: [] }] }), 'already a Minecraft command');
  has(problems({ items: [sword], keys: [{ id: 'kick', name: 'Kick', key: 'mouse1', do: [] }] }), '"key" is one key');
  has(problems({ items: [sword], hud: [{ text: 'x', anchor: 'middle' }] }), '"anchor" is one of');
  has(problems({ items: [sword], hud: [{ text: 'x', if: { day: true } }] }), 'unknown condition "day"');
  has(problems({ items: [sword], events: [{ on: 'sneeze', do: [] }] }), '"on" must be one of');
  assert.equal(parseDefinition('{ "items": ').error.startsWith('mod.json is not valid JSON'), true);
  assert.equal(parseDefinition('[]').error, 'mod.json must be one JSON object.');
  assert.match(lintInstant({ files: [] }).errors[0], /no "@@@ FILE mod\.json"/);
});

test('cheat actions need cheat mode, and cheat mods are locked and client-only', () => {
  const fly = { keys: [{ id: 'fly', name: 'Fly', key: 'f', do: [{ action: 'if', condition: { sneaking: false }, then: [{ action: 'flight', mode: 'toggle' }] }] }] };
  assert.equal(validateDefinition(fly, {}).needsCheatMode, true, 'found even when nested');
  assert.deepEqual(validateDefinition(fly, { cheats: true }), { errors: [], needsCheatMode: false });
  assert.equal(validateDefinition(KITCHEN_DEFINITION, { texturePaths: new Set() }).needsCheatMode, false);

  const reply = `@@@ MOD\nid: sky_walker\nname: Sky Walker\n@@@ FILE mod.json\n${JSON.stringify(fly)}\n@@@ NOTES\nx\n@@@ END`;
  const normal = instant(reply);
  assert.equal(lint(normal).needsCheatMode, true);
  const cheat = instant(reply, { cheats: true });
  assert.deepEqual(lint(cheat), { errors: [], safety: [], needsCheatMode: false });
  const jar = entriesOf(cheat);
  assert.equal(JSON.parse(text(jar.get('fabric.mod.json'))).environment, 'client');
  assert.equal(JSON.parse(text(jar.get('shard_mod.json'))).single_player_only, true);
  // the description cannot switch the lock off by itself: the app decides
  const sneaky = withDefinition(cheat, (def) => { def.single_player_only = false; });
  assert.ok(lint(sneaky).errors.some((e) => e.includes('unknown section "single_player_only"')));
  assert.equal(normalizeProject(JSON.parse(JSON.stringify(cheat))).cheats, true);
});

test('engine classes are renamed into the mod\'s own package, and stay valid class files', () => {
  assert.ok(ENGINE_CLASSES.length >= 10);
  const replacements = [[ENGINE_PACKAGE, 'shardmods/my_mod'], [ENGINE_PACKAGE.replace(/\//g, '.'), 'shardmods.my_mod']];
  for (const compiled of ENGINE_CLASSES) {
    const original = Uint8Array.from(Buffer.from(compiled.data, 'base64'));
    const before = readClass(original);
    const moved = relocateClass(original, replacements);
    const after = readClass(moved);
    assert.equal(before.name, compiled.path.replace(/\.class$/, ''));
    assert.equal(after.name, before.name.replace(ENGINE_PACKAGE, 'shardmods/my_mod'));
    assert.equal(after.strings.length, before.strings.length);
    assert.equal(after.restLength, before.restLength, 'nothing after the constant pool changes');
    assert.ok(!after.strings.some((s) => s.includes('shard_dev')), `${compiled.path} still mentions the engine's own package`);
  }
  const jar = entriesOf(example());
  assert.ok(jar.has('shardmods/storm_crystal/ShardEngine.class'));
  assert.ok(![...jar.keys()].some((path) => path.includes('shard_dev')));
  assert.throws(() => relocateClass(Uint8Array.of(1, 2, 3, 4, 0, 0, 0, 0, 0, 1), replacements), /not a class file/);
});

test('jar: a real zip, optionally with Fabric API inside; the bundle wraps it with instructions', () => {
  const project = example();
  const files = unzip(buildJar(project));
  assert.ok(files.has('fabric.mod.json') && files.has('shard_mod.json') && files.has('META-INF/MANIFEST.MF'));
  assert.equal(jarName(project), 'storm_crystal-1.0.0-mc26.3.jar');
  assert.ok(!JSON.parse(text(files.get('fabric.mod.json'))).jars);

  const fabricApi = Uint8Array.of(80, 75, 5, 6, ...new Array(18).fill(0)); // stand-in bytes
  const bundled = unzip(buildJar(project, { fabricApi }));
  const nested = `META-INF/jars/fabric-api-${TARGET.fabricApi}.jar`;
  assert.deepEqual(JSON.parse(text(bundled.get('fabric.mod.json'))).jars, [{ file: nested }]);
  assert.deepEqual([...bundled.get(nested)], [...fabricApi]);

  const bundle = unzip(buildJarBundle(project, { fabricApi }));
  assert.deepEqual([...bundle.keys()], ['storm_crystal-1.0.0-mc26.3.jar', 'HOW TO PLAY.txt', 'shard-project.json']);
  assert.ok(unzip(bundle.get('storm_crystal-1.0.0-mc26.3.jar')).has('shardmods/storm_crystal/ShardEngine.class'));
  assert.match(text(bundle.get('HOW TO PLAY.txt')), /You need Minecraft 26\.3 with Fabric Loader/);
  assert.match(text(bundle.get('HOW TO PLAY.txt')), /Fabric API is already inside/);
  assert.match(text(unzip(buildJarBundle(project)).get('HOW TO PLAY.txt')), /You also need the Fabric API mod/);
  assert.deepEqual(normalizeProject(JSON.parse(text(bundle.get('shard-project.json')))).files, project.files);
  assert.throws(() => buildJar({ ...project, files: [] }), (error) => error instanceof ShardError && error.code === 'bad_project');
});

test('engine loop: instant is the default, needs one request and no compiler', async () => {
  const calls = [];
  const ask = async ({ system, user, onText }) => {
    calls.push({ system, user });
    onText(INSTANT_EXAMPLE_REPLY);
    return { text: INSTANT_EXAMPLE_REPLY, truncated: false };
  };
  let compiled = false;
  const result = await runShard({ mode: 'create', request: 'storm staff', proofread: true, ask, build: async () => { compiled = true; return { ok: true }; } });
  assert.equal(calls.length, 1, 'no proofreading round');
  assert.equal(compiled, false);
  assert.equal(calls[0].system, systemPromptFor('instant'));
  assert.ok(calls[0].system.includes('You do not write Java') && !calls[0].system.includes('GuiGraphicsExtractor'));
  assert.equal(result.project.kind, 'instant');
  assert.deepEqual(result.build, { ok: true, instant: true, skipped: false, reason: null, errors: null, jarName: 'storm_crystal-1.0.0-mc26.3.jar' });
  assert.equal(result.project.minecraft, DEFAULT_MINECRAFT);
  assert.ok(buildJar(result.project).length > 100_000);

  // a later change keeps the kind, whatever the app asks for
  const change = async ({ system, user }) => {
    calls.push({ system, user });
    return { text: '@@@ NOTES\nChanged.\n@@@ END', truncated: false };
  };
  const changed = await runShard({ mode: 'revise', request: 'cheaper', kind: 'java', project: result.project, ask: change });
  assert.equal(changed.project.kind, 'instant');
  assert.equal(calls[1].system, systemPromptFor('instant'));
  assert.match(calls[1].user, /Reply with mod\.json in full if anything in it changes/);
});

test('engine loop: checker problems go back to the model; cheats need the mode', async () => {
  const broken = INSTANT_EXAMPLE_REPLY.replace('"action": "lightning"', '"action": "thunderbolt"');
  const calls = [];
  const ask = async ({ user }) => {
    calls.push(user);
    return { text: calls.length === 1 ? broken : INSTANT_EXAMPLE_REPLY, truncated: false };
  };
  const result = await runShard({ mode: 'create', request: 'x', ask });
  assert.equal(calls.length, 2);
  assert.match(calls[1], /unknown action "thunderbolt"/);
  assert.match(calls[1], /Use only the sections, fields, actions and conditions/);
  assert.deepEqual(result.checks, []);

  const fly = `@@@ MOD\nid: sky_walker\nname: Sky Walker\n@@@ FILE mod.json\n{"commands":[{"name":"fly","do":[{"action":"flight"}]}]}\n@@@ NOTES\nx\n@@@ END`;
  await assert.rejects(runShard({ mode: 'create', request: 'fly', ask: async () => ({ text: fly, truncated: false }) }), (e) => e.code === 'needs_cheats');
  const seen = [];
  const locked = await runShard({ mode: 'create', request: 'fly', cheats: true, ask: async ({ user }) => { seen.push(user); return { text: fly, truncated: false }; } });
  assert.ok(seen[0].startsWith('MODE: single-player cheats'));
  assert.equal(locked.project.cheats, true);
  assert.equal(JSON.parse(text(entriesOf(locked.project).get('shard_mod.json'))).single_player_only, true);

  // a model that never fixes its description: the result says so instead of pretending
  const stuck = await runShard({ mode: 'create', request: 'x', ask: async () => ({ text: broken, truncated: false }) });
  assert.equal(stuck.build.ok, false);
  assert.match(stuck.build.errors, /thunderbolt/);
});

test('versions: an instant mod is built for the Minecraft version it carries', () => {
  assert.deepEqual(MINECRAFT_VERSIONS, ['26.3', '26.2']);
  assert.ok(MINECRAFT_VERSIONS.includes(DEFAULT_MINECRAFT) && MINECRAFT_VERSIONS.includes(JAVA_MINECRAFT));
  for (const version of MINECRAFT_VERSIONS) assert.ok(TARGETS[version].fabricApi.endsWith(`+${version}`), 'each version has its own Fabric API build');

  // the default, and anything unknown, is the newest version
  assert.equal(example().minecraft, '26.3');
  assert.equal(instant(INSTANT_EXAMPLE_REPLY, { minecraft: '1.21' }).minecraft, '26.3');
  // a Java source project has one version, whatever is asked for
  assert.equal(applyReply(null, parseReply(EXAMPLE_REPLY), { minecraft: '26.2' }).project.minecraft, JAVA_MINECRAFT);

  const old = instant(INSTANT_EXAMPLE_REPLY, { minecraft: '26.2' });
  assert.equal(old.minecraft, '26.2');
  assert.deepEqual(lint(old), { errors: [], safety: [], needsCheatMode: false });
  assert.equal(jarName(old), 'storm_crystal-1.0.0-mc26.2.jar');

  // the version survives a later change and a save/reopen; a saved mod without one is 26.3
  assert.equal(applyReply(old, parseReply('@@@ NOTES\nChanged.\n@@@ END'), { kind: 'instant' }).project.minecraft, '26.2');
  assert.equal(normalizeProject(JSON.parse(JSON.stringify(old))).minecraft, '26.2');
  const { minecraft: _, ...unversioned } = old;
  assert.equal(normalizeProject(unversioned).minecraft, '26.3');
});

test('versions: 26.2 gets its own data formats, engine classes and Fabric API', () => {
  const project = instant(KITCHEN_REPLY, { minecraft: '26.2' });
  assert.deepEqual(lint(project), { errors: [], safety: [], needsCheatMode: false });
  const jar = entriesOf(project);
  const newer = entriesOf(instant(KITCHEN_REPLY));
  const json = (path, from = jar) => JSON.parse(text(from.get(path)));

  assert.equal(json('fabric.mod.json').depends.minecraft, '~26.2');
  assert.equal(json('fabric.mod.json', newer).depends.minecraft, '~26.3');

  // loot tables: 26.2 still has "functions" and "conditions"
  const ore = json('data/engine_test/loot_table/blocks/ruby_ore.json').pools[0].entries[0].children;
  assert.equal(ore[0].conditions[0].condition, 'minecraft:match_tool');
  assert.deepEqual(ore[1].functions.map((step) => step.function), ['minecraft:set_count', 'minecraft:apply_bonus', 'minecraft:explosion_decay']);
  assert.deepEqual(json('data/engine_test/loot_table/blocks/ruby_block.json').pools[0].conditions, [{ condition: 'minecraft:survives_explosion' }]);
  assert.equal(json('data/engine_test/loot_table/entities/guard.json').pools[0].entries[0].functions[0].function, 'minecraft:set_count');
  const lootText = [...jar].filter(([path]) => path.includes('/loot_table/')).map(([, data]) => text(data)).join('');
  assert.ok(!lootText.includes('"modifier"') && !lootText.includes('can_silk_touch'), 'nothing in the 26.3 loot format');
  const newerOre = json('data/engine_test/loot_table/blocks/ruby_ore.json', newer).pools[0].entries[0].children;
  assert.deepEqual(newerOre[1].modifier.map((step) => step.type), ore[1].functions.map((step) => step.function));

  // ore features: another folder, settings under "config", block states as objects
  assert.ok(!jar.has('data/engine_test/worldgen/feature/ore_0.json') && !newer.has('data/engine_test/worldgen/configured_feature/ore_0.json'));
  const feature = json('data/engine_test/worldgen/configured_feature/ore_0.json');
  const newerFeature = json('data/engine_test/worldgen/feature/ore_0.json', newer);
  assert.equal(feature.type, 'minecraft:ore');
  assert.deepEqual(feature.config.targets[0].state, { Name: 'engine_test:ruby_ore' });
  assert.equal(newerFeature.targets[0].state, 'engine_test:ruby_ore');
  assert.equal(feature.config.size, newerFeature.size);
  assert.deepEqual(json('data/engine_test/worldgen/placed_feature/ore_0.json'), json('data/engine_test/worldgen/placed_feature/ore_0.json', newer));

  // everything else is the same file for file
  const differs = [...jar.keys()].filter((path) => !newer.has(path) || text(jar.get(path)) !== text(newer.get(path)));
  for (const path of differs) {
    assert.match(path, /^(fabric\.mod\.json|data\/engine_test\/(loot_table|worldgen\/configured_feature)\/.*|shardmods\/engine_test\/(Client)?Compat\.class)$/, path);
  }

  // the engine: shared classes plus the version's own, all renamed into the mod
  for (const version of MINECRAFT_VERSIONS) {
    assert.deepEqual(ENGINE_VERSION_CLASSES[version].map((c) => c.path), [`${ENGINE_PACKAGE}/ClientCompat.class`, `${ENGINE_PACKAGE}/Compat.class`]);
  }
  assert.notEqual(ENGINE_VERSION_CLASSES['26.2'][1].data, ENGINE_VERSION_CLASSES['26.3'][1].data);
  assert.ok(jar.has('shardmods/engine_test/Compat.class') && jar.has('shardmods/engine_test/ClientCompat.class') && jar.has('shardmods/engine_test/ShardEngine.class'));
  assert.ok(decoder.decode(jar.get('shardmods/engine_test/Compat.class')).includes('26.2'));
  assert.ok(decoder.decode(newer.get('shardmods/engine_test/Compat.class')).includes('26.3'));

  // Fabric API goes in under the name of the build for that version
  const fabricApi = Uint8Array.of(80, 75, 5, 6, ...new Array(18).fill(0));
  const bundled = entriesOf(project, { fabricApi });
  assert.deepEqual(json('fabric.mod.json', bundled).jars, [{ file: 'META-INF/jars/fabric-api-0.161.0+26.2.jar' }]);
  assert.ok(bundled.has('META-INF/jars/fabric-api-0.161.0+26.2.jar'));
  assert.match(text(unzip(buildJarBundle(project)).get('HOW TO PLAY.txt')), /You need Minecraft 26\.2 with Fabric Loader/);
  assert.equal(engineClasses('26.2').length, ENGINE_CLASSES.length + 2);
  assert.throws(() => engineClasses('1.21'), (error) => error instanceof ShardError && error.code === 'bad_project');
});

test('versions: the model is told which Minecraft it writes for, and a change keeps it', async () => {
  assert.match(systemPromptFor('instant', '26.2'), /a Fabric mod for Minecraft 26\.2\./);
  assert.match(systemPromptFor('instant'), /a Fabric mod for Minecraft 26\.3\./);
  assert.equal(systemPromptFor('instant', 'nonsense'), systemPromptFor('instant', '26.3'));
  assert.equal(systemPromptFor('java', '26.2'), systemPromptFor('java'), 'Java source has one version');

  const systems = [];
  const ask = async ({ system }) => {
    systems.push(system);
    return { text: systems.length === 1 ? INSTANT_EXAMPLE_REPLY : '@@@ NOTES\nChanged.\n@@@ END', truncated: false };
  };
  const made = await runShard({ mode: 'create', request: 'storm staff', minecraft: '26.2', ask });
  assert.equal(made.project.minecraft, '26.2');
  assert.equal(made.build.jarName, 'storm_crystal-1.0.0-mc26.2.jar');
  const changed = await runShard({ mode: 'revise', request: 'cheaper', minecraft: '26.3', project: made.project, ask });
  assert.equal(changed.project.minecraft, '26.2', 'a change keeps the version of the mod');
  assert.deepEqual(systems, [systemPromptFor('instant', '26.2'), systemPromptFor('instant', '26.2')]);

  const java = await runShard({ mode: 'create', request: 'storm staff', kind: 'java', minecraft: '26.2', ask: async () => ({ text: EXAMPLE_REPLY, truncated: false }) });
  assert.equal(java.project.minecraft, JAVA_MINECRAFT);
});
