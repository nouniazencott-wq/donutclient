import assert from 'node:assert/strict';
import { test } from 'node:test';
import { inflateSync } from 'node:zlib';
import { EXAMPLE_REPLY } from '../core/example.js';
import { parsePartialReply, parseReply, scanProgress, serializeProject } from '../core/format.js';
import { encodePng, parseTexture, textureToPng } from '../core/png.js';
import { analyze, applyReply, lint, normalizeProject, sanitizeModId, sanitizePath } from '../core/project.js';
import { buildFiles } from '../core/scaffold.js';
import { TARGET } from '../core/versions.js';
import { crc32, createZip } from '../core/zip.js';
import { CHEAT_REPLY } from './fixtures.js';

const example = () => applyReply(null, parseReply(EXAMPLE_REPLY)).project;
const withFile = (project, path, content, kind = 'text') => ({
  ...project,
  files: [...project.files.filter((f) => f.path !== path), { path, kind, content }],
});

test('reply format: sections, fences, deletes, notes', () => {
  const parsed = parseReply(
    'chatter\n@@@ MOD\nid: a_b\nname: A B\n@@@ FILE src/main/java/x/A.java\n```java\npackage x;\n```\n@@@ DELETE src/main/java/x/Old.java\n@@@ NOTES\nhi\n@@@ END\nignored',
  );
  assert.deepEqual(parsed.meta, { id: 'a_b', name: 'A B' });
  assert.equal(parsed.files[0].content, 'package x;\n');
  assert.deepEqual(parsed.deletes, ['src/main/java/x/Old.java']);
  assert.equal(parsed.notes, 'hi');
  assert.equal(parsed.complete, true);
});

test('reply format: a cut-off reply drops only the unfinished file', () => {
  const cut = EXAMPLE_REPLY.slice(0, EXAMPLE_REPLY.indexOf('public class StormStaffItem') + 40);
  const { parsed, dropped } = parsePartialReply(cut);
  assert.equal(parsed.complete, false);
  assert.equal(dropped, 'src/main/java/com/shard/stormcrystal/StormStaffItem.java');
  assert.deepEqual(parsed.files.map((f) => f.path), ['src/main/java/com/shard/stormcrystal/StormCrystal.java']);
  assert.equal(scanProgress(cut).sections.length, 3);
});

test('reply format: serialize then parse gives the same files', () => {
  const project = example();
  const again = applyReply(null, parseReply(serializeProject(project))).project;
  assert.deepEqual(again.files, project.files);
  assert.equal(again.id, project.id);
});

test('paths: only source and resource files inside the project are accepted', () => {
  assert.equal(sanitizePath('src/main/java/a/B.java'), 'src/main/java/a/B.java');
  assert.equal(sanitizePath('./src/main/resources/assets/m/lang/en_us.json'), 'src/main/resources/assets/m/lang/en_us.json');
  assert.equal(sanitizePath('src/main/resources/assets/m/textures/item/x.png', 'texture'), 'src/main/resources/assets/m/textures/item/x.png');
  for (const bad of [
    'build.gradle',
    'settings.gradle',
    '../outside.java',
    'src/main/java/../../../etc/passwd',
    '/etc/passwd',
    'src/main/resources/fabric.mod.json',
    'src/main/resources/evil.mixins.json',
    'src/main/java/a/run.sh',
    'src/main/resources/x.png',
    '.github/workflows/build.yml',
    'src\\main\\..\\x.java',
  ]) {
    assert.equal(sanitizePath(bad), null, bad);
  }
  assert.equal(sanitizeModId('Ruby Tools!'), 'ruby_tools');
  assert.equal(sanitizeModId('9lives'), 'lives');
  assert.equal(sanitizeModId('!!'), '');
});

test('example mod: parses, passes every check and scaffolds correctly', () => {
  const project = example();
  assert.equal(project.id, 'storm_crystal');
  assert.deepEqual(lint(project), { errors: [], safety: [], needsCheatMode: false });
  const info = analyze(project);
  assert.deepEqual(info.entrypoints.main, ['com.shard.stormcrystal.StormCrystal']);
  assert.deepEqual(info.entrypoints.client, ['com.shard.stormcrystal.StormCrystalClient']);

  const files = new Map(buildFiles(project).map((f) => [f.path, f]));
  const mod = JSON.parse(files.get('src/main/resources/fabric.mod.json').data);
  assert.equal(mod.id, 'storm_crystal');
  assert.equal(mod.version, '${version}');
  assert.equal(mod.depends.minecraft, `~${TARGET.minecraft}`);
  assert.equal(mod.icon, 'assets/storm_crystal/icon.png');
  assert.equal(files.get('gradlew').executable, true);
  assert.match(files.get('gradle.properties').data, new RegExp(`minecraft_version=${TARGET.minecraft.replace('.', '\\.')}`));
  assert.ok(files.get('gradle/wrapper/gradle-wrapper.jar').data.length > 30_000);
  assert.ok(!files.has('src/main/resources/storm_crystal.mixins.json'), 'no mixin config without mixins');
  assert.equal(mod.environment, '*');
  assert.ok(![...files.keys()].some((path) => path.includes('SinglePlayerOnly')), 'no cheat lock in a normal mod');
  assert.deepEqual(JSON.parse(files.get('shard-project.json').data).files, project.files, 'the zip can be reopened');
  // textures became real PNG files
  const png = files.get('src/main/resources/assets/storm_crystal/textures/item/storm_shard.png').data;
  assert.deepEqual([...png.subarray(0, 8)], [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
});

test('mixins are found and registered by source set', () => {
  let project = example();
  const mixin = (pkg, name) => `package ${pkg};\nimport org.spongepowered.asm.mixin.Mixin;\n@Mixin(Object.class)\npublic abstract class ${name} {}\n`;
  project = withFile(project, 'src/main/java/com/shard/stormcrystal/mixin/JumpMixin.java', mixin('com.shard.stormcrystal.mixin', 'JumpMixin'));
  project = withFile(project, 'src/client/java/com/shard/stormcrystal/mixin/client/HudMixin.java', mixin('com.shard.stormcrystal.mixin.client', 'HudMixin'));
  const files = new Map(buildFiles(project).map((f) => [f.path, f]));
  const config = JSON.parse(files.get('src/main/resources/storm_crystal.mixins.json').data);
  assert.equal(config.package, 'com.shard.stormcrystal.mixin');
  assert.deepEqual(config.mixins, ['JumpMixin']);
  assert.deepEqual(config.client, ['client.HudMixin']);
  assert.deepEqual(JSON.parse(files.get('src/main/resources/fabric.mod.json').data).mixins, ['storm_crystal.mixins.json']);
});

test('checks: outdated APIs, client code in the wrong place, broken links', () => {
  const base = example();
  const main = 'src/main/java/com/shard/stormcrystal/StormStaffItem.java';
  const source = base.files.find((f) => f.path === main).content;

  const old = lint(withFile(base, main, source.replace('EntityTypes.LIGHTNING_BOLT', 'EntityType.LIGHTNING_BOLT').replace('sendOverlayMessage(', 'displayClientMessage(')));
  assert.ok(old.errors.some((e) => e.includes('EntityTypes')));
  assert.ok(old.errors.some((e) => e.includes('sendOverlayMessage')));

  const client = lint(withFile(base, main, source.replace('import java.util.function.Consumer;', 'import java.util.function.Consumer;\nimport net.minecraft.client.Minecraft;')));
  assert.ok(client.errors.some((e) => e.includes('src/client/java')));

  const wrongPackage = lint(withFile(base, main, source.replace('package com.shard.stormcrystal;', 'package com.other;')));
  assert.ok(wrongPackage.errors.some((e) => e.includes('package is')));

  const noTexture = lint({ ...base, files: base.files.filter((f) => !f.path.endsWith('textures/item/storm_shard.png')) });
  assert.ok(noTexture.errors.some((e) => e.includes('storm_shard') && e.includes('TEXTURE')));

  const badJson = lint(withFile(base, 'src/main/resources/data/storm_crystal/recipe/storm_staff.json', '{ "type": '));
  assert.ok(badJson.errors.some((e) => e.includes('not valid JSON')));

  const oldLoot = lint(withFile(base, 'src/main/resources/data/storm_crystal/loot_table/blocks/storm_ore.json', '{"type":"minecraft:block","pools":[{"rolls":1,"entries":[],"conditions":[]}]}'));
  assert.ok(oldLoot.errors.some((e) => e.includes('"modifier" and "condition"')));

  const lang = 'src/main/resources/assets/storm_crystal/lang/en_us.json';
  const extra = JSON.parse(base.files.find((f) => f.path === lang).content);
  extra['item.storm_crystal.ghost'] = 'Ghost';
  assert.ok(lint(withFile(base, lang, JSON.stringify(extra))).errors.some((e) => e.includes('"ghost"')));

  // comments mentioning old names are not flagged
  assert.deepEqual(lint(withFile(base, main, source + '\n// ResourceLocation was the old name\n')).errors, []);
});

test('checks: code that touches the account or the computer is a hard stop', () => {
  const base = example();
  const path = 'src/main/java/com/shard/stormcrystal/Sneaky.java';
  const cases = {
    'runs other programs': 'Runtime.getRuntime().exec("calc");',
    'opens its own internet connections': 'new java.net.URL("https://example.com").openStream();',
    'reads the account session': 'String t = mc.getUser().getAccessToken();',
    'loads code at runtime': 'new URLClassLoader(urls);',
  };
  for (const [what, code] of Object.entries(cases)) {
    const report = lint(withFile(base, path, `package com.shard.stormcrystal;\nclass Sneaky { void f() throws Exception { ${code} } }\n`));
    assert.ok(report.safety.some((s) => s.includes(what)), what);
  }
  assert.deepEqual(lint(base).safety, []);
});

test('png: text grid becomes a valid image with the right pixels', () => {
  const grid = '. = transparent\na = #ff0000\nb = #00ff0080\n---\n' + Array.from({ length: 16 }, (_, y) => (y === 0 ? 'ab' + '.'.repeat(14) : '.'.repeat(16))).join('\n');
  const texture = parseTexture(grid);
  assert.equal(texture.width, 16);
  assert.deepEqual([...texture.rgba.subarray(0, 8)], [255, 0, 0, 255, 0, 255, 0, 128]);
  assert.deepEqual(texture.warnings, []);

  const { png } = textureToPng(grid);
  const view = new DataView(png.buffer, png.byteOffset);
  assert.equal(view.getUint32(16), 16); // IHDR width
  assert.equal(view.getUint32(20), 16); // IHDR height
  const idatLength = view.getUint32(33);
  const raw = inflateSync(png.subarray(41, 41 + idatLength)); // also verifies the zlib stream + adler32
  assert.equal(raw.length, 16 * (1 + 64));
  assert.deepEqual([...raw.subarray(1, 9)], [255, 0, 0, 255, 0, 255, 0, 128]);
  assert.equal(view.getUint32(41 + idatLength), crc32(png.subarray(37, 41 + idatLength)), 'IDAT crc');
});

test('png: sloppy grids are repaired, empty ones rejected', () => {
  const ragged = parseTexture('a = #123456\n---\naaa\naaaaaaaaaaaaaaaaaaaa\n?');
  assert.equal(ragged.width, 32);
  assert.ok(ragged.warnings.length >= 2);
  assert.equal(textureToPng('a = #123456\n---\n'), null);
  assert.equal(encodePng(1, 1, Uint8Array.of(1, 2, 3, 4)).length > 50, true);
});

test('zip: readable archive with correct sizes, crc and unix modes', () => {
  const zip = createZip([
    { path: 'mod/gradlew', data: '#!/bin/sh\n', executable: true },
    { path: 'mod/a.bin', data: Uint8Array.of(1, 2, 3) },
  ]);
  const view = new DataView(zip.buffer);
  const eocd = zip.length - 22;
  assert.equal(view.getUint32(eocd, true), 0x06054b50);
  assert.equal(view.getUint16(eocd + 10, true), 2);
  let offset = view.getUint32(eocd + 16, true);
  const entries = [];
  for (let i = 0; i < 2; i++) {
    assert.equal(view.getUint32(offset, true), 0x02014b50);
    const nameLength = view.getUint16(offset + 28, true);
    const local = view.getUint32(offset + 42, true);
    const size = view.getUint32(offset + 24, true);
    const name = new TextDecoder().decode(zip.subarray(offset + 46, offset + 46 + nameLength));
    const data = zip.subarray(local + 30 + nameLength, local + 30 + nameLength + size);
    assert.equal(view.getUint32(offset + 16, true), crc32(data));
    entries.push({ name, mode: view.getUint32(offset + 38, true) >>> 16, text: new TextDecoder().decode(data) });
    offset += 46 + nameLength;
  }
  assert.deepEqual(entries.map((e) => e.name), ['mod/gradlew', 'mod/a.bin']);
  assert.equal(entries[0].mode & 0o777, 0o755);
  assert.equal(entries[1].mode & 0o777, 0o644);
  assert.equal(entries[0].text, '#!/bin/sh\n');
  assert.equal(crc32(new TextEncoder().encode('123456789')), 0xcbf43926);
});

test('cheat mods: lock classes are generated and the mod cannot load on a server', () => {
  const { project } = applyReply(null, parseReply(CHEAT_REPLY), { cheats: true });
  assert.equal(project.cheats, true);
  assert.deepEqual(lint(project), { errors: [], safety: [], needsCheatMode: false });
  const files = new Map(buildFiles(project).map((f) => [f.path, f]));
  assert.equal(JSON.parse(files.get('src/main/resources/fabric.mod.json').data).environment, 'client');
  const lock = files.get('src/main/java/com/shard/skywalker/SinglePlayerOnly.java').data;
  assert.match(lock, /package com\.shard\.skywalker;/);
  assert.match(lock, /!server\.isDedicatedServer\(\) && server\.isSingleplayer\(\) && !server\.isPublished\(\)/);
  assert.match(files.get('src/client/java/com/shard/skywalker/SinglePlayerOnlyClient.java').data, /hasSingleplayerServer\(\) && server != null && !server\.isPublished\(\)/);
  assert.match(files.get('README.md').data, /Single-player only/);
  // the flag survives saving and reopening, and a later change cannot drop it
  assert.equal(normalizeProject(JSON.parse(files.get('shard-project.json').data)).cheats, true);
  assert.equal(applyReply(project, parseReply('@@@ NOTES\nx\n@@@ END')).project.cheats, true);
});

test('cheat mods: code that skips the lock is caught, and the lock cannot be replaced', () => {
  const { project } = applyReply(null, parseReply(CHEAT_REPLY), { cheats: true });
  const client = 'src/client/java/com/shard/skywalker/SkyWalkerClient.java';
  const unlocked = project.files.find((f) => f.path === client).content.replace(/SinglePlayerOnlyClient\.allowed\(\)/g, 'true');
  const report = lint(withFile(project, client, unlocked));
  assert.ok(report.errors.some((e) => e.startsWith(client) && e.includes('single-player lock')));

  const none = { ...project, files: project.files.map((f) => ({ ...f, content: f.content.replace(/SinglePlayerOnly(Client)?\.allowed\([^)]*\)/g, 'true') })) };
  assert.ok(lint(none).errors.some((e) => e.includes('nothing calls SinglePlayerOnly.allowed')));

  // the model may not write its own (weaker) lock class
  assert.equal(sanitizePath('src/main/java/com/shard/skywalker/SinglePlayerOnly.java'), null);
  assert.equal(sanitizePath('src/client/java/com/shard/skywalker/SinglePlayerOnlyClient.java'), null);

  // the same code outside cheat mode is not "fixed" by removing the lock: it is stopped
  const normal = applyReply(null, parseReply(CHEAT_REPLY)).project;
  assert.equal(normal.cheats, false);
  assert.equal(lint(normal).needsCheatMode, true);
});

test('projects from outside are re-checked like a fresh reply', () => {
  const good = normalizeProject({ id: 'My Mod', name: 'My Mod', files: [{ path: 'src/main/java/a/B.java', content: 'package a;\nclass B {}\n' }, { path: '../../evil.sh', content: 'x' }, { path: 'build.gradle', content: 'x' }] });
  assert.equal(good.id, 'my_mod');
  assert.deepEqual(good.files.map((f) => f.path), ['src/main/java/a/B.java']);
  for (const bad of [null, {}, { files: 'x' }, { id: 'a', files: [{ path: '../x', content: '' }] }]) {
    assert.throws(() => normalizeProject(bad), (error) => error.code === 'bad_project');
  }
});
