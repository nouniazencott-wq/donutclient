// The mod description ("mod.json") that instant mods are made of: checking it,
// and turning it into every resource file a Minecraft mod needs.
//
// The AI writes one small JSON file and the textures. Everything else in the
// jar (names, models, loot tables, tags, recipes, ore generation) is generated
// here from templates that were verified on a real Minecraft server, so the AI
// cannot get those formats wrong. The description itself is carried out in the
// game by the pre-compiled engine in engine/ - keep the two in step.

import { targetFor } from './versions.js';

export const DEFINITION_FORMAT = 1;

const ID = /^[a-z][a-z0-9_]{1,40}$/;
const SECTIONS = ['items', 'blocks', 'mobs', 'effects', 'tool_materials', 'armor_materials', 'recipes', 'ores', 'commands', 'keys', 'hud', 'events'];
const ITEM_TYPES = ['item', 'sword', 'pickaxe', 'axe', 'shovel', 'hoe', 'helmet', 'chestplate', 'leggings', 'boots'];
const TOOL_TYPES = ['sword', 'pickaxe', 'axe', 'shovel', 'hoe'];
const ARMOR_TYPES = ['helmet', 'chestplate', 'leggings', 'boots'];
const VANILLA_TOOL_MATERIALS = ['wood', 'stone', 'copper', 'iron', 'gold', 'diamond', 'netherite'];
const VANILLA_ARMOR_MATERIALS = ['leather', 'iron', 'gold', 'diamond', 'netherite'];
const MOB_LIKE = ['zombie', 'husk', 'skeleton', 'spider', 'creeper', 'cow', 'pig', 'chicken'];
const EVENT_TYPES = ['join', 'respawn', 'death', 'tick', 'block_break', 'attack_block', 'use_block', 'attack', 'kill', 'hurt'];
const ANCHORS = ['top_left', 'top_right', 'bottom_left', 'bottom_right', 'top_center', 'above_hotbar'];
const KEY_NAMES = /^([a-z0-9]|f[1-9]|f1[0-2]|space|tab|shift|ctrl|alt|up|down|left|right|comma|period|minus|equal|semicolon|apostrophe|slash|backslash|grave\.accent|left\.bracket|right\.bracket|caps\.lock|insert|delete|home|end|page\.up|page\.down)$/;
const VANILLA_COMMANDS = new Set('give tp teleport kill time weather gamemode gamerule say tell msg me help list seed spawnpoint summon effect enchant fill setblock clear xp experience locate op deop ban kick stop reload difficulty tag team title tellraw execute data function'.split(' '));

// Every action the engine knows, with the lists of further actions it may hold.
const ACTIONS = {
  message: [], effect: [], clear_effect: [], heal: [], feed: [], damage: [], ignite: [], extinguish: [], lightning: ['miss'], explode: ['miss'],
  spawn: ['miss'], shoot: [], teleport: ['miss'], save_position: [], launch: [], give: [], take: ['else'], xp: [], particles: [], sound: [],
  set_block: ['miss'], break_block: ['miss'], damage_item: [], consume_item: [], cooldown: [], set_var: [], add_var: [], if: ['then', 'else'],
  chance: ['then', 'else'], nearby: ['each'], delay: ['then'], command: [], stop: [], look_target: ['then', 'miss'], find_block: ['then', 'miss'],
  attribute: [], flight: [], god: [],
};
// Only for single-player cheat mods. The engine refuses them in any other mod as well.
const CHEAT_ACTIONS = new Set(['flight', 'god']);
const CONDITIONS = new Set(['holding', 'wearing', 'sneaking', 'sprinting', 'on_ground', 'in_water', 'on_fire', 'health_below', 'health_above', 'below_y', 'above_y',
  'has_effect', 'has_item', 'var', 'chance', 'day', 'raining', 'dimension', 'target_is', 'block_is', 'not', 'any']);
const HUD_CONDITIONS = new Set(['holding', 'wearing', 'sneaking', 'sprinting', 'in_water', 'health_below', 'health_above', 'var', 'not']);

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const list = (value) => (Array.isArray(value) ? value : value === undefined || value === null ? [] : [value]);
const titleCase = (id) => String(id).replace(/_/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());

export function parseDefinition(text) {
  try {
    const def = JSON.parse(text);
    return isObject(def) ? { def } : { error: 'mod.json must be one JSON object.' };
  } catch (error) {
    return { error: `mod.json is not valid JSON (${error.message}).` };
  }
}

/** The mod's own things, by kind. */
function inventory(def) {
  const ids = (section) => list(def[section]).filter(isObject).map((entry) => entry.id).filter((id) => typeof id === 'string');
  const mobs = list(def.mobs).filter(isObject);
  return {
    items: new Set([...ids('items'), ...ids('blocks'), ...mobs.filter((m) => m.egg !== false).map((m) => `${m.id}_spawn_egg`)]),
    blocks: new Set(ids('blocks')),
    mobs: new Set(ids('mobs')),
    effects: new Set(ids('effects')),
    toolMaterials: new Set(ids('tool_materials')),
    armorMaterials: new Set(ids('armor_materials')),
  };
}

/** "storm_shard" -> "<mod>:storm_shard"; "stick" -> "minecraft:stick"; "#minecraft:logs" stays a tag. */
export function resolve(name, own, modId) {
  const text = String(name ?? '').trim().toLowerCase();
  const tag = text.startsWith('#') ? '#' : '';
  const bare = tag ? text.slice(1) : text;
  if (bare.includes(':')) return tag + bare;
  return `${tag}${own.has(bare) ? modId : 'minecraft'}:${bare}`;
}

/**
 * Check a description. `texturePaths` is the set of textures the reply drew
 * ("textures/item/storm_shard.png", ...).
 * @returns {{errors: string[], needsCheatMode: boolean}}
 */
export function validateDefinition(def, { cheats = false, texturePaths = new Set() } = {}) {
  const errors = [];
  let needsCheatMode = false;
  const own = inventory(def);
  const fail = (message) => errors.push(message);

  for (const key of Object.keys(def)) {
    if (!SECTIONS.includes(key) && key !== 'format') fail(`mod.json: unknown section "${key}". Sections are: ${SECTIONS.join(', ')}.`);
  }
  for (const section of SECTIONS) {
    if (def[section] !== undefined && !Array.isArray(def[section])) fail(`mod.json: "${section}" must be a list.`);
  }

  const seen = new Map();
  const checkId = (where, entry, kind) => {
    if (!isObject(entry)) return fail(`${where}: must be an object.`), false;
    if (typeof entry.id !== 'string' || !ID.test(entry.id)) return fail(`${where}: "id" must be lowercase snake_case (letters, digits, underscores), got ${JSON.stringify(entry.id)}.`), false;
    const key = `${kind}:${entry.id}`;
    if (seen.has(key)) fail(`${where}: the id "${entry.id}" is used twice.`);
    seen.set(key, true);
    return true;
  };
  const needTexture = (path, what) => {
    if (!texturePaths.has(path)) fail(`${what} has no texture: add a section "@@@ TEXTURE ${path}".`);
  };

  const checkCondition = (where, condition, allowed = CONDITIONS) => {
    if (condition === undefined) return;
    if (!isObject(condition)) return fail(`${where}: a condition must be an object like {"holding": "my_item"}.`);
    for (const [key, value] of Object.entries(condition)) {
      if (!allowed.has(key)) fail(`${where}: unknown condition "${key}". Known: ${[...allowed].join(', ')}.`);
      if (key === 'not') checkCondition(where, value, allowed);
      if (key === 'any') list(value).forEach((option) => checkCondition(where, option, allowed));
    }
  };

  const checkActions = (where, actions, depth = 0) => {
    if (actions === undefined) return;
    if (!Array.isArray(actions)) return fail(`${where}: must be a list of actions.`);
    if (depth > 8) return fail(`${where}: actions are nested too deep.`);
    actions.forEach((action, index) => {
      const here = `${where}[${index}]`;
      if (!isObject(action) || typeof action.action !== 'string') return fail(`${here}: every action is an object with an "action" name.`);
      const nested = ACTIONS[action.action];
      if (!nested) return fail(`${here}: unknown action "${action.action}". Known actions: ${Object.keys(ACTIONS).filter((a) => !CHEAT_ACTIONS.has(a)).join(', ')}.`);
      if (CHEAT_ACTIONS.has(action.action) && !cheats) needsCheatMode = true;
      for (const key of nested) checkActions(`${here}.${key}`, action[key], depth + 1);
      if (action.action === 'if') checkCondition(`${here}.condition`, action.condition);
      const requires = { message: 'text', effect: 'effect', spawn: 'entity', give: 'item', take: 'item', set_block: 'block', command: 'run', sound: 'sound', find_block: 'blocks', set_var: 'name', add_var: 'name' }[action.action];
      if (requires && (action[requires] === undefined || action[requires] === '')) fail(`${here}: "${action.action}" needs "${requires}".`);
      if (action.action === 'command' && /^\s*\/?(op|deop|ban|ban-ip|pardon|kick|stop|whitelist|save-off)\b/.test(String(action.run ?? ''))) {
        fail(`${here}: that command is not something a mod should run.`);
      }
    });
  };

  // items
  list(def.items).forEach((item, index) => {
    const where = `items[${index}]`;
    if (!checkId(where, item, 'item')) return;
    const type = item.type ?? 'item';
    if (!ITEM_TYPES.includes(type)) fail(`${where} (${item.id}): unknown type "${type}". Types: ${ITEM_TYPES.join(', ')}. Food is a normal item with a "food" object.`);
    if (typeof item.name !== 'string' || !item.name.trim()) fail(`${where} (${item.id}): needs a "name" to show in game.`);
    if (TOOL_TYPES.includes(type) && item.material !== undefined && !own.toolMaterials.has(item.material) && !VANILLA_TOOL_MATERIALS.includes(item.material)) {
      fail(`${where} (${item.id}): tool material "${item.material}" is not in tool_materials and is not one of ${VANILLA_TOOL_MATERIALS.join(', ')}.`);
    }
    if (ARMOR_TYPES.includes(type) && item.material !== undefined && !own.armorMaterials.has(item.material) && !VANILLA_ARMOR_MATERIALS.includes(item.material)) {
      fail(`${where} (${item.id}): armor material "${item.material}" is not in armor_materials and is not one of ${VANILLA_ARMOR_MATERIALS.join(', ')}.`);
    }
    if (item.food !== undefined && !isObject(item.food)) fail(`${where} (${item.id}): "food" must be an object like {"nutrition": 6, "saturation": 0.6}.`);
    if (item.tooltip !== undefined && !list(item.tooltip).every((line) => typeof line === 'string')) fail(`${where} (${item.id}): "tooltip" is a list of text lines.`);
    for (const hook of ['on_use', 'on_use_block', 'on_hit', 'on_eat']) checkActions(`${where}.${hook}`, item[hook]);
    for (const ticker of ['held', 'worn']) {
      if (item[ticker] === undefined) continue;
      if (!isObject(item[ticker])) fail(`${where}.${ticker}: must be {"every": ticks, "do": [actions]}.`);
      else checkActions(`${where}.${ticker}.do`, item[ticker].do);
    }
    needTexture(`textures/item/${item.id}.png`, `Item "${item.id}"`);
  });

  // blocks
  list(def.blocks).forEach((block, index) => {
    const where = `blocks[${index}]`;
    if (!checkId(where, block, 'item')) return;
    if (typeof block.name !== 'string' || !block.name.trim()) fail(`${where} (${block.id}): needs a "name" to show in game.`);
    if (block.tool !== undefined && !['pickaxe', 'axe', 'shovel', 'hoe'].includes(block.tool)) fail(`${where} (${block.id}): "tool" is pickaxe, axe, shovel or hoe.`);
    if (block.tier !== undefined && !['stone', 'iron', 'diamond'].includes(block.tier)) fail(`${where} (${block.id}): "tier" is stone, iron or diamond (leave it out for any tool).`);
    if (block.xp !== undefined && !(Array.isArray(block.xp) && block.xp.length === 2)) fail(`${where} (${block.id}): "xp" is [min, max].`);
    if (isObject(block.drops) && typeof block.drops.item !== 'string') fail(`${where} (${block.id}): "drops" needs an "item".`);
    for (const hook of ['on_step', 'on_use', 'on_break']) checkActions(`${where}.${hook}`, block[hook]);
    const split = texturePaths.has(`textures/block/${block.id}_top.png`) || texturePaths.has(`textures/block/${block.id}_side.png`);
    if (split) {
      needTexture(`textures/block/${block.id}_top.png`, `Block "${block.id}" (top)`);
      needTexture(`textures/block/${block.id}_side.png`, `Block "${block.id}" (side)`);
    } else {
      needTexture(`textures/block/${block.id}.png`, `Block "${block.id}"`);
    }
  });

  // mobs, effects, materials
  list(def.mobs).forEach((mob, index) => {
    const where = `mobs[${index}]`;
    if (!checkId(where, mob, 'mob')) return;
    if (!MOB_LIKE.includes(mob.like)) fail(`${where} (${mob.id}): "like" must be one of ${MOB_LIKE.join(', ')} (the vanilla mob it looks and behaves like).`);
    if (typeof mob.name !== 'string' || !mob.name.trim()) fail(`${where} (${mob.id}): needs a "name".`);
    checkActions(`${where}.on_death`, mob.on_death);
    if (mob.egg !== false) needTexture(`textures/item/${mob.id}_spawn_egg.png`, `The spawn egg of "${mob.id}"`);
  });
  list(def.effects).forEach((effect, index) => {
    const where = `effects[${index}]`;
    if (!checkId(where, effect, 'effect')) return;
    if (typeof effect.name !== 'string') fail(`${where} (${effect.id}): needs a "name".`);
    checkActions(`${where}.do`, effect.do);
  });
  list(def.tool_materials).forEach((material, index) => checkId(`tool_materials[${index}]`, material, 'tool_material'));
  list(def.armor_materials).forEach((material, index) => checkId(`armor_materials[${index}]`, material, 'armor_material'));

  // recipes
  list(def.recipes).forEach((recipe, index) => {
    const where = `recipes[${index}]`;
    if (!isObject(recipe)) return fail(`${where}: must be an object.`);
    if (typeof recipe.result !== 'string') return fail(`${where}: needs a "result" item.`);
    const result = resolve(recipe.result, own.items, 'own');
    if (result.startsWith('minecraft:') && !recipe.result.includes(':') && !own.items.has(recipe.result)) {
      fail(`${where}: result "${recipe.result}" is not one of this mod's items. Write "minecraft:${recipe.result}" if a vanilla item is meant.`);
    }
    if (recipe.shaped !== undefined) {
      const rows = list(recipe.shaped);
      if (rows.length < 1 || rows.length > 3 || !rows.every((row) => typeof row === 'string' && row.length >= 1 && row.length <= 3)) fail(`${where}: "shaped" is 1 to 3 rows of 1 to 3 characters.`);
      else if (new Set(rows.map((row) => row.length)).size > 1) fail(`${where}: every "shaped" row must be the same width (pad with spaces).`);
      for (const symbol of new Set(rows.join('').replace(/ /g, ''))) {
        if (!isObject(recipe.key) || typeof recipe.key[symbol] !== 'string') fail(`${where}: the symbol "${symbol}" is not explained in "key".`);
      }
    } else if (recipe.shapeless !== undefined) {
      if (!Array.isArray(recipe.shapeless) || recipe.shapeless.length < 1 || recipe.shapeless.length > 9) fail(`${where}: "shapeless" is a list of 1 to 9 items.`);
    } else if (typeof recipe.smelt !== 'string') {
      fail(`${where}: needs "shaped", "shapeless" or "smelt".`);
    }
  });

  // ores
  list(def.ores).forEach((ore, index) => {
    const where = `ores[${index}]`;
    if (!isObject(ore) || !own.blocks.has(ore.block)) fail(`${where}: "block" must be one of this mod's blocks.`);
    if (isObject(ore) && ore.dimension !== undefined && !['overworld', 'nether', 'end'].includes(ore.dimension)) fail(`${where}: "dimension" is overworld, nether or end.`);
  });

  // commands, keys, hud, events
  const commandNames = new Set();
  list(def.commands).forEach((command, index) => {
    const where = `commands[${index}]`;
    if (!isObject(command) || typeof command.name !== 'string' || !/^[a-z][a-z0-9_]{0,30}$/.test(command.name)) return fail(`${where}: "name" is the command word without the slash, lowercase.`);
    if (VANILLA_COMMANDS.has(command.name)) fail(`${where}: /${command.name} is already a Minecraft command. Pick another name.`);
    if (commandNames.has(command.name)) fail(`${where}: /${command.name} is defined twice.`);
    commandNames.add(command.name);
    checkActions(`${where}.do`, command.do);
  });
  list(def.keys).forEach((key, index) => {
    const where = `keys[${index}]`;
    if (!checkId(where, key, 'key')) return;
    if (typeof key.name !== 'string') fail(`${where} (${key.id}): needs a "name" for the controls screen.`);
    if (typeof key.key !== 'string' || !KEY_NAMES.test(key.key.toLowerCase())) fail(`${where} (${key.id}): "key" is one key like "r", "f6", "space" or "left.bracket".`);
    checkActions(`${where}.do`, key.do);
  });
  list(def.hud).forEach((entry, index) => {
    const where = `hud[${index}]`;
    if (!isObject(entry) || typeof entry.text !== 'string' || !entry.text.trim()) return fail(`${where}: needs "text".`);
    if (entry.anchor !== undefined && !ANCHORS.includes(entry.anchor)) fail(`${where}: "anchor" is one of ${ANCHORS.join(', ')}.`);
    checkCondition(`${where}.if`, entry.if, HUD_CONDITIONS);
  });
  list(def.events).forEach((event, index) => {
    const where = `events[${index}]`;
    if (!isObject(event) || !EVENT_TYPES.includes(event.on)) return fail(`${where}: "on" must be one of ${EVENT_TYPES.join(', ')}.`);
    checkCondition(`${where}.if`, event.if);
    checkActions(`${where}.do`, event.do);
  });

  const empty = SECTIONS.every((section) => list(def[section]).length === 0);
  if (empty) fail('mod.json describes nothing: add items, blocks, mobs, commands, keys, hud or events.');
  return { errors: [...new Set(errors)].slice(0, 40), needsCheatMode };
}

// ---- resources generated from the description ---------------------------------------------

const json = (value) => JSON.stringify(value, null, 2) + '\n';

// Data file formats that differ between the Minecraft versions in versions.js.
// Each was read out of that version's own game files and loaded on a real server.
//
// Loot tables: a step that changes a drop is [type, fields].
//   26.3   "modifier": [{ "type": ... }],  "condition": { "type": ... }
//   26.2   "functions": [{ "function": ... }],  "conditions": [{ "condition": ... }]
// Ore features: 26.3 keeps them in worldgen/feature with the settings at the top
// level; 26.2 in worldgen/configured_feature with the settings under "config".
const DATA_FORMATS = {
  '26.3': {
    steps: (steps) => ({ modifier: steps.map(([type, fields]) => ({ type, ...fields })) }),
    silkTouch: { condition: 'minecraft:tool/can_silk_touch' },
    survivesExplosion: { condition: { type: 'minecraft:survives_explosion' } },
    oreFeature: (id, index, settings) => ({ path: `data/${id}/worldgen/feature/ore_${index}.json`, value: { type: 'minecraft:ore', ...settings } }),
    blockState: (name) => name,
  },
  '26.2': {
    steps: (steps) => ({ functions: steps.map(([type, fields]) => ({ function: type, ...fields })) }),
    silkTouch: {
      conditions: [{
        condition: 'minecraft:match_tool',
        predicate: { predicates: { 'minecraft:enchantments': [{ enchantments: 'minecraft:silk_touch', levels: { min: 1 } }] } },
      }],
    },
    survivesExplosion: { conditions: [{ condition: 'minecraft:survives_explosion' }] },
    oreFeature: (id, index, settings) => ({ path: `data/${id}/worldgen/configured_feature/ore_${index}.json`, value: { type: 'minecraft:ore', config: settings } }),
    blockState: (name) => ({ Name: name }),
  },
};
const TOOL_TAGS = { sword: 'swords', pickaxe: 'pickaxes', axe: 'axes', shovel: 'shovels', hoe: 'hoes', helmet: 'head_armor', chestplate: 'chest_armor', leggings: 'leg_armor', boots: 'foot_armor' };

/**
 * Every text resource of the finished mod, as {path, data} with jar paths
 * (assets/..., data/..., shard_mod.json). Textures are added by jar.js.
 */
export function deriveResources(project, def) {
  const id = project.id;
  const target = targetFor(project);
  const format = DATA_FORMATS[target.minecraft];
  const own = inventory(def);
  const ref = (name) => resolve(name, own.items, id);
  const files = [];
  const add = (path, value) => files.push({ path, data: typeof value === 'string' ? value : json(value) });
  const has = (path) => project.files.some((file) => file.kind === 'texture' && file.path === path);
  const tags = new Map();
  const tag = (path, value) => tags.set(path, [...(tags.get(path) ?? []), value]);

  const lang = { [`itemGroup.${id}.main`]: project.name, [`key.category.${id}.main`]: project.name };

  const itemFiles = (name, model) => {
    add(`assets/${id}/items/${name}.json`, { model: { type: 'minecraft:model', model } });
  };

  for (const item of list(def.items).filter(isObject)) {
    const type = item.type ?? 'item';
    lang[`item.${id}.${item.id}`] = item.name ?? titleCase(item.id);
    itemFiles(item.id, `${id}:item/${item.id}`);
    const handheld = item.handheld ?? TOOL_TYPES.includes(type);
    add(`assets/${id}/models/item/${item.id}.json`, { parent: handheld ? 'minecraft:item/handheld' : 'minecraft:item/generated', textures: { layer0: `${id}:item/${item.id}` } });
    if (TOOL_TAGS[type]) tag(`data/minecraft/tags/item/${TOOL_TAGS[type]}.json`, `${id}:${item.id}`);
  }

  for (const block of list(def.blocks).filter(isObject)) {
    lang[`block.${id}.${block.id}`] = block.name ?? titleCase(block.id);
    add(`assets/${id}/blockstates/${block.id}.json`, { variants: { '': { model: `${id}:block/${block.id}` } } });
    if (has(`textures/block/${block.id}_top.png`)) {
      add(`assets/${id}/models/block/${block.id}.json`, {
        parent: 'minecraft:block/cube_bottom_top',
        textures: {
          top: `${id}:block/${block.id}_top`,
          side: `${id}:block/${block.id}_side`,
          bottom: `${id}:block/${block.id}_${has(`textures/block/${block.id}_bottom.png`) ? 'bottom' : 'top'}`,
        },
      });
    } else {
      add(`assets/${id}/models/block/${block.id}.json`, { parent: 'minecraft:block/cube_all', textures: { all: `${id}:block/${block.id}` } });
    }
    itemFiles(block.id, `${id}:block/${block.id}`);

    if (block.tool) tag(`data/minecraft/tags/block/mineable/${block.tool}.json`, `${id}:${block.id}`);
    if (block.tier) tag(`data/minecraft/tags/block/needs_${block.tier}_tool.json`, `${id}:${block.id}`);

    const drops = block.drops ?? 'self';
    if (drops === 'nothing') continue;
    const self = { type: 'minecraft:item', name: `${id}:${block.id}` };
    let pool;
    if (isObject(drops)) {
      const min = Math.max(1, Math.round(drops.min ?? 1));
      const max = Math.max(min, Math.round(drops.max ?? min));
      const steps = [];
      if (max > 1) steps.push(['minecraft:set_count', { count: { type: 'minecraft:uniform', min, max } }]);
      if (drops.fortune !== false) steps.push(['minecraft:apply_bonus', { enchantment: 'minecraft:fortune', formula: 'minecraft:ore_drops' }]);
      steps.push(['minecraft:explosion_decay', {}]);
      const dropped = { type: 'minecraft:item', name: ref(drops.item), ...format.steps(steps) };
      pool = { rolls: 1, entries: [drops.silk_touch === false ? dropped : { type: 'minecraft:alternatives', children: [{ ...self, ...format.silkTouch }, dropped] }] };
    } else {
      pool = { rolls: 1, ...format.survivesExplosion, entries: [self] };
    }
    add(`data/${id}/loot_table/blocks/${block.id}.json`, { type: 'minecraft:block', pools: [pool] });
  }

  for (const mob of list(def.mobs).filter(isObject)) {
    lang[`entity.${id}.${mob.id}`] = mob.name ?? titleCase(mob.id);
    if (mob.egg !== false) {
      const egg = `${mob.id}_spawn_egg`;
      lang[`item.${id}.${egg}`] = `${mob.name ?? titleCase(mob.id)} Spawn Egg`;
      itemFiles(egg, `${id}:item/${egg}`);
      add(`assets/${id}/models/item/${egg}.json`, { parent: 'minecraft:item/generated', textures: { layer0: `${id}:item/${egg}` } });
    }
    const drops = list(mob.drops).filter(isObject);
    if (drops.length) {
      add(`data/${id}/loot_table/entities/${mob.id}.json`, {
        type: 'minecraft:entity',
        pools: drops.map((drop) => {
          const min = Math.max(0, Math.round(drop.min ?? 1));
          const max = Math.max(min, Math.round(drop.max ?? min));
          return { rolls: 1, entries: [{ type: 'minecraft:item', name: ref(drop.item), ...format.steps([['minecraft:set_count', { count: { type: 'minecraft:uniform', min, max } }]]) }] };
        }),
      });
    }
  }

  for (const effect of list(def.effects).filter(isObject)) lang[`effect.${id}.${effect.id}`] = effect.name ?? titleCase(effect.id);
  for (const key of list(def.keys).filter(isObject)) lang[`key.${id}.${key.id}`] = key.name ?? titleCase(key.id);

  for (const material of [...list(def.tool_materials), ...list(def.armor_materials)].filter(isObject)) {
    add(`data/${id}/tags/item/repairs_${material.id}.json`, { values: material.repair ? [ref(material.repair)] : [] });
  }

  list(def.recipes).filter(isObject).forEach((recipe, index) => {
    const result = { id: ref(recipe.result), ...(recipe.count > 1 ? { count: Math.min(64, Math.round(recipe.count)) } : {}) };
    const name = `${String(recipe.result).replace(/^.*:/, '')}_${index}`;
    if (recipe.shaped !== undefined) {
      const key = Object.fromEntries(Object.entries(recipe.key ?? {}).map(([symbol, item]) => [symbol, ref(item)]));
      add(`data/${id}/recipe/${name}.json`, { type: 'minecraft:crafting_shaped', category: 'misc', key, pattern: list(recipe.shaped), result });
    } else if (recipe.shapeless !== undefined) {
      add(`data/${id}/recipe/${name}.json`, { type: 'minecraft:crafting_shapeless', category: 'misc', ingredients: list(recipe.shapeless).map(ref), result });
    } else if (recipe.smelt !== undefined) {
      const cooking = { category: 'misc', ingredient: ref(recipe.smelt), result, experience: recipe.xp ?? 0.7 };
      add(`data/${id}/recipe/${name}.json`, { type: 'minecraft:smelting', cookingtime: 200, ...cooking });
      if (recipe.blast !== false && own.blocks.has(recipe.smelt)) add(`data/${id}/recipe/${name}_blasting.json`, { type: 'minecraft:blasting', cookingtime: 100, ...cooking });
    }
  });

  list(def.ores).filter(isObject).forEach((ore, index) => {
    const state = format.blockState(`${id}:${ore.block}`);
    const replaces = (tagName) => ({ state, target: { predicate_type: 'minecraft:tag_match', tag: tagName } });
    const targets = ore.dimension === 'nether' ? [replaces('minecraft:base_stone_nether')]
      : ore.dimension === 'end' ? [{ state, target: { predicate_type: 'minecraft:block_match', block: 'minecraft:end_stone' } }]
      : [replaces('minecraft:stone_ore_replaceables'), replaces('minecraft:deepslate_ore_replaceables')];
    const feature = format.oreFeature(id, index, { size: Math.min(32, Math.max(1, Math.round(ore.size ?? 6))), discard_chance_on_air_exposure: 0.0, targets });
    add(feature.path, feature.value);
    const min = Math.round(ore.min_y ?? -48);
    const max = Math.max(min + 1, Math.round(ore.max_y ?? 48));
    add(`data/${id}/worldgen/placed_feature/ore_${index}.json`, {
      feature: `${id}:ore_${index}`,
      placement: [
        { type: 'minecraft:count', count: Math.min(40, Math.max(1, Math.round(ore.per_chunk ?? 6))) },
        { type: 'minecraft:in_square' },
        { type: 'minecraft:height_range', height: { type: 'minecraft:uniform', min_inclusive: { absolute: min }, max_inclusive: { absolute: max } } },
        { type: 'minecraft:biome' },
      ],
    });
  });

  for (const [path, values] of tags) add(path, { values: [...new Set(values)] });
  add(`assets/${id}/lang/en_us.json`, lang);
  add('shard_mod.json', { ...def, format: DEFINITION_FORMAT, single_player_only: Boolean(project.cheats) });
  add('fabric.mod.json', {
    schemaVersion: 1,
    id,
    version: '1.0.0',
    name: project.name,
    description: project.description || `${project.name}, made with Shard AI.`,
    authors: ['Made with Shard AI'],
    license: 'MIT',
    ...(has('icon.png') ? { icon: `assets/${id}/icon.png` } : {}),
    // Cheat mods load on game clients only, so a dedicated server refuses them.
    environment: project.cheats ? 'client' : '*',
    entrypoints: { main: [`shardmods.${id}.ShardEngine`], client: [`shardmods.${id}.ShardEngineClient`] },
    depends: { fabricloader: `>=${target.loader}`, minecraft: `~${target.minecraft}`, java: `>=${target.java}`, 'fabric-api': '*' },
  });
  return files;
}

/** Static checks for an instant project (same shape as project.js lint). */
export function lintInstant(project) {
  const definition = project.files.find((file) => file.path === 'mod.json');
  if (!definition) return { errors: ['There is no "@@@ FILE mod.json" section. The whole mod is described in that one file.'], safety: [], needsCheatMode: false };
  const { def, error } = parseDefinition(definition.content);
  if (error) return { errors: [error], safety: [], needsCheatMode: false };
  const texturePaths = new Set(project.files.filter((file) => file.kind === 'texture').map((file) => file.path));
  const { errors, needsCheatMode } = validateDefinition(def, { cheats: Boolean(project.cheats), texturePaths });
  return { errors, safety: [], needsCheatMode };
}
