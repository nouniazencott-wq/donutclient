// A small single-player cheat mod in reply format, as the model is expected to
// write one: every handler asks the generated SinglePlayerOnly lock first.
// Compiled against Minecraft by test/pipeline.test.js (SHARD_TEST_BUILD=1).

export const CHEAT_REPLY = String.raw`@@@ MOD
id: sky_walker
name: Sky Walker
description: Press F to fly in survival and use /god to stop taking damage. Single-player only.
@@@ FILE src/main/java/com/shard/skywalker/SkyWalker.java
package com.shard.skywalker;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public class SkyWalker implements ModInitializer {
    public static final String MOD_ID = "sky_walker";
    private static final Set<UUID> GODS = new HashSet<>();

    public record ToggleFlightPayload() implements CustomPacketPayload {
        public static final Type<ToggleFlightPayload> TYPE = new Type<>(id("toggle_flight"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToggleFlightPayload> CODEC = StreamCodec.unit(new ToggleFlightPayload());

        @Override
        public Type<ToggleFlightPayload> type() {
            return TYPE;
        }
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.serverboundPlay().register(ToggleFlightPayload.TYPE, ToggleFlightPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ToggleFlightPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (!SinglePlayerOnly.allowed(player)) return;
            boolean on = !player.getAbilities().mayfly;
            player.getAbilities().mayfly = on;
            if (!on) player.getAbilities().flying = false;
            player.onUpdateAbilities();
            player.sendOverlayMessage(Component.translatable(on ? "message.sky_walker.fly_on" : "message.sky_walker.fly_off"));
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
                dispatcher.register(Commands.literal("god").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    if (!SinglePlayerOnly.allowed(player)) {
                        context.getSource().sendFailure(Component.translatable("message.sky_walker.single_player_only"));
                        return 0;
                    }
                    boolean on = GODS.add(player.getUUID());
                    if (!on) GODS.remove(player.getUUID());
                    context.getSource().sendSuccess(() -> Component.translatable(on ? "message.sky_walker.god_on" : "message.sky_walker.god_off"), false);
                    return 1;
                })));

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!SinglePlayerOnly.allowed(entity)) return true;
            return !(entity instanceof ServerPlayer player && GODS.contains(player.getUUID()));
        });
    }
}
@@@ FILE src/client/java/com/shard/skywalker/SkyWalkerClient.java
package com.shard.skywalker;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public class SkyWalkerClient implements ClientModInitializer {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(SkyWalker.id("main"));
    private static KeyMapping flyKey;

    @Override
    public void onInitializeClient() {
        flyKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sky_walker.fly", InputConstants.Type.KEYBOARD, InputConstants.KEY_F, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (flyKey.consumeClick()) {
                if (client.player == null) continue;
                if (!SinglePlayerOnlyClient.allowed()) {
                    client.player.sendOverlayMessage(Component.translatable("message.sky_walker.single_player_only"));
                    continue;
                }
                ClientPlayNetworking.send(new SkyWalker.ToggleFlightPayload());
            }
        });

        HudElementRegistry.addLast(SkyWalker.id("flight_status"), (graphics, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!SinglePlayerOnlyClient.allowed() || mc.player == null || mc.gui.hud.isHidden()) return;
            if (mc.player.getAbilities().mayfly && !mc.player.isCreative()) {
                graphics.text(mc.font, Component.translatable("hud.sky_walker.flight"), 6, 6, 0xFF8FD3FF);
            }
        });
    }
}
@@@ FILE src/main/resources/assets/sky_walker/lang/en_us.json
{
  "key.sky_walker.fly": "Toggle flight",
  "key.category.sky_walker.main": "Sky Walker",
  "message.sky_walker.fly_on": "Flight on",
  "message.sky_walker.fly_off": "Flight off",
  "message.sky_walker.god_on": "God mode on",
  "message.sky_walker.god_off": "God mode off",
  "message.sky_walker.single_player_only": "This only works in single-player.",
  "hud.sky_walker.flight": "Flight ready"
}
@@@ TEXTURE src/main/resources/assets/sky_walker/icon.png
n = #101a33
w = #e8fbff
c = #8fd3ff
b = #3f7fd9
---
nnnnnnnnnnnnnnnn
nnnnnnnnnnnnnnnn
nnnnnwwnnnnnnnnn
nnnnwccwnnwwnnnn
nnnwccccwwccwnnn
nnwccccccccccwnn
nnwcccccccccccwn
nnnwbbbbbbbbbwnn
nnnnnnnnnnnnnnnn
nnnnnnnnwnnnnnnn
nnnnnnnwcwnnnnnn
nnnnnnwcccwnnnnn
nnnnnnnbbbnnnnnn
nnnnnnnnnnnnnnnn
nnnnnnnnnnnnnnnn
nnnnnnnnnnnnnnnn
@@@ NOTES
**Single-player only.** These cheats switch off on multiplayer servers and when a world is opened to LAN.

- Press **F** to switch flying on and off in survival.
- Type **/god** to stop taking damage; type it again to switch it off.
@@@ END
`;

// An instant mod that touches every part of the engine: each item type, every
// action and condition, each event, all eight mob bases. Used to check the
// description rules in unit tests, and (scripts/engine-selftest.mjs) to run the
// whole engine on a real server.
const flat = (colour) => `a = ${colour}\n---\n${Array.from({ length: 16 }, () => 'a'.repeat(16)).join('\n')}\n`;

const EVERY_ACTION = [
  { action: 'message', text: 'Hello {player} at {x} {y} {z} hp {health}/{max_health} coins {var:coins}', color: 'gold' },
  { action: 'message', text: 'bar', style: 'actionbar' },
  { action: 'message', text: 'big', style: 'title', color: '#ff8800' },
  { action: 'message', text: 'small', style: 'subtitle', to: 'all' },
  { action: 'effect', effect: 'minecraft:speed', seconds: 5, level: 2 },
  { action: 'effect', effect: 'sizzle', seconds: 'infinite', who: 'target', hide_particles: true },
  { action: 'clear_effect', effect: 'minecraft:speed' },
  { action: 'clear_effect', effect: 'all', who: 'target' },
  { action: 'heal', amount: 'full' },
  { action: 'heal', amount: 2, who: 'target' },
  { action: 'feed', amount: 'full' },
  { action: 'damage', amount: 1, who: 'target', type: 'player' },
  { action: 'damage', amount: 1, who: 'target', type: 'fire' },
  { action: 'ignite', seconds: 2, who: 'target' },
  { action: 'extinguish', who: 'target' },
  { action: 'lightning', at: 'look', range: 16, miss: [{ action: 'message', text: 'miss' }] },
  { action: 'lightning', at: 'target', up: 1 },
  { action: 'explode', power: 1, at: 'block', breaks_blocks: false },
  { action: 'spawn', entity: 'guard', at: 'self', count: 2, spread: 2 },
  { action: 'spawn', entity: 'minecraft:chicken', at: 'look_side', miss: [] },
  { action: 'shoot', projectile: 'snowball' },
  { action: 'shoot', projectile: 'arrow', speed: 2 },
  { action: 'shoot', projectile: 'fireball', power: 1 },
  { action: 'shoot', projectile: 'small_fireball' },
  { action: 'shoot', projectile: 'tnt', fuse: 20 },
  { action: 'save_position', name: 'home' },
  { action: 'teleport', to: 'up', blocks: 2 },
  { action: 'teleport', to: 'forward', blocks: 1 },
  { action: 'teleport', to: 'look', range: 8, miss: [] },
  { action: 'teleport', to: 'saved', name: 'home', miss: [{ action: 'message', text: 'no home' }] },
  { action: 'teleport', to: 'saved', name: 'nowhere', miss: [] },
  { action: 'launch', up: 0.5, forward: 0.5 },
  { action: 'launch', up: 0.3, who: 'target', add: true },
  { action: 'give', item: 'ruby', count: 70 },
  { action: 'give', item: 'minecraft:diamond' },
  { action: 'take', item: 'ruby', count: 3, else: [{ action: 'message', text: 'no rubies' }] },
  { action: 'take', item: 'minecraft:bedrock', count: 1, else: [] },
  { action: 'xp', points: 5 },
  { action: 'xp', levels: 1 },
  { action: 'particles', particle: 'flame', count: 5 },
  { action: 'particles', particle: 'minecraft:heart', at: 'target' },
  { action: 'sound', sound: 'minecraft:entity.experience_orb.pickup', pitch: 1.2 },
  { action: 'set_block', block: 'minecraft:glowstone', at: 'block', up: 3 },
  { action: 'set_block', block: 'ruby_block', at: 'block', up: 4, only_air: true },
  { action: 'break_block', at: 'block', up: 3, drop: false },
  { action: 'damage_item', amount: 1 },
  { action: 'cooldown', ticks: 10 },
  { action: 'set_var', name: 'coins', value: 5 },
  { action: 'add_var', name: 'coins', value: 2, max: 6 },
  { action: 'if', condition: { var: { name: 'coins', min: 6, max: 6 }, not: { sneaking: true }, any: [{ day: true }, { day: false }] }, then: [{ action: 'message', text: 'rich' }], else: [{ action: 'message', text: 'poor' }] },
  { action: 'if', condition: { holding: 'everything_wand', wearing: ['ruby_helmet'], sprinting: false, on_ground: true, in_water: false, on_fire: false, health_above: 0, health_below: 9999, above_y: -9999, below_y: 9999, has_effect: 'minecraft:speed', has_item: { item: 'ruby', count: 1 }, chance: 1, raining: false, dimension: 'overworld', target_is: 'animal', block_is: '#minecraft:dirt' }, then: [], else: [] },
  { action: 'chance', percent: 50, then: [{ action: 'xp', points: 1 }], else: [{ action: 'xp', points: 2 }] },
  { action: 'nearby', radius: 8, kind: 'mobs', limit: 5, each: [{ action: 'effect', effect: 'minecraft:glowing', seconds: 2, who: 'target' }, { action: 'damage', amount: 1, who: 'target' }] },
  { action: 'look_target', range: 12, then: [{ action: 'ignite', seconds: 1, who: 'target' }], miss: [] },
  { action: 'find_block', blocks: ['#minecraft:dirt', 'minecraft:grass_block', 'ruby_ore'], radius: 6, then: [{ action: 'message', text: 'found at {px} {py} {pz}, {distance} away' }, { action: 'particles', particle: 'end_rod', at: 'point' }], miss: [{ action: 'message', text: 'none' }] },
  { action: 'attribute', attribute: 'movement_speed', amount: 0.5, operation: 'multiply', ticks: 5 },
  { action: 'attribute', attribute: 'max_health', amount: 4, key: 'b', permanent: true },
  { action: 'attribute', attribute: 'max_health', key: 'b', remove: true },
  { action: 'delay', ticks: 3, then: [{ action: 'message', text: 'later' }, { action: 'delay', ticks: 2, then: [{ action: 'xp', points: 1 }] }] },
  { action: 'command', run: 'time set day' },
  { action: 'command', run: '/effect give @s minecraft:jump_boost 1 0' },
  { action: 'consume_item', count: 1 },
  { action: 'stop' },
  { action: 'message', text: 'never shown' },
];

export const KITCHEN_DEFINITION = {
  items: [
    { id: 'ruby', name: 'Ruby', rarity: 'uncommon', glint: true, fireproof: true, tooltip: ['Shiny', 'Very shiny'] },
    { id: 'everything_wand', name: 'Everything Wand', handheld: true, durability: 500, use_durability: 1, cooldown: 5, rarity: 'epic',
      on_use: EVERY_ACTION, on_use_block: [{ action: 'set_block', block: 'minecraft:gold_block', at: 'block', up: 1 }], on_hit: [{ action: 'ignite', seconds: 3, who: 'target' }],
      held: { every: 1, do: [{ action: 'particles', particle: 'enchant', count: 2 }] } },
    { id: 'ruby_sword', name: 'Ruby Sword', type: 'sword', material: 'ruby', attack_damage: 4, attack_speed: -2.2, on_hit: [{ action: 'chance', percent: 100, then: [{ action: 'lightning', at: 'target' }] }] },
    { id: 'ruby_pickaxe', name: 'Ruby Pickaxe', type: 'pickaxe', material: 'ruby' },
    { id: 'ruby_axe', name: 'Ruby Axe', type: 'axe', material: 'diamond' },
    { id: 'ruby_shovel', name: 'Ruby Shovel', type: 'shovel', material: 'ruby' },
    { id: 'ruby_hoe', name: 'Ruby Hoe', type: 'hoe', material: 'iron' },
    { id: 'ruby_helmet', name: 'Ruby Helmet', type: 'helmet', material: 'ruby', worn: { every: 1, do: [{ action: 'effect', effect: 'minecraft:night_vision', seconds: 12, hide_particles: true }] } },
    { id: 'ruby_chestplate', name: 'Ruby Chestplate', type: 'chestplate', material: 'ruby' },
    { id: 'ruby_leggings', name: 'Ruby Leggings', type: 'leggings', material: 'ruby' },
    { id: 'ruby_boots', name: 'Ruby Boots', type: 'boots', material: 'netherite' },
    { id: 'spicy_taco', name: 'Spicy Taco', max_stack: 16, food: { nutrition: 7, saturation: 0.8, always_edible: true, eat_seconds: 0.8, effects: [{ effect: 'minecraft:speed', seconds: 30, level: 2 }, { effect: 'sizzle', seconds: 3, chance: 0.5 }] },
      on_eat: [{ action: 'message', text: 'Spicy!' }] },
  ],
  blocks: [
    { id: 'ruby_block', name: 'Block of Ruby', hardness: 5, resistance: 6, tool: 'pickaxe', tier: 'iron', sound: 'metal' },
    { id: 'ruby_ore', name: 'Ruby Ore', hardness: 3, tool: 'pickaxe', tier: 'iron', xp: [3, 7], drops: { item: 'ruby', min: 1, max: 2 } },
    { id: 'bouncy_block', name: 'Bouncy Block', hardness: 0.8, tool: 'axe', sound: 'slime', light: 7, slippery: 0.8, speed: 1.1, jump: 1.2, soft_landing: true,
      on_step: [{ action: 'launch', up: 1.2 }, { action: 'particles', particle: 'happy_villager' }], on_use: [{ action: 'message', text: 'Boing' }], on_break: [{ action: 'xp', points: 1 }] },
    { id: 'ghost_block', name: 'Ghost Block', hardness: 0.5, tool: 'shovel', drops: 'nothing', sound: 'wool' },
    { id: 'layer_log', name: 'Layer Log', hardness: 2, tool: 'axe', sound: 'wood', drops: { item: 'minecraft:stick', min: 2, max: 4, fortune: false, silk_touch: false } },
  ],
  mobs: [
    { id: 'guard', name: 'Guard', like: 'zombie', health: 60, damage: 8, speed: 0.3, scale: 1.3, knockback_resistance: 0.5, drops: [{ item: 'ruby', min: 0, max: 2 }, { item: 'minecraft:bone', min: 1, max: 1 }],
      on_death: [{ action: 'explode', power: 1, at: 'target' }], spawn: { weight: 5, min: 1, max: 2 } },
    { id: 'dune_walker', name: 'Dune Walker', like: 'husk', health: 30 },
    { id: 'bone_archer', name: 'Bone Archer', like: 'skeleton', speed: 0.3, spawn: { weight: 5, dimension: 'nether' } },
    { id: 'cave_crawler', name: 'Cave Crawler', like: 'spider', scale: 0.6 },
    { id: 'boomer', name: 'Boomer', like: 'creeper', health: 10, egg: false },
    { id: 'moo', name: 'Moo', like: 'cow', health: 40, spawn: { weight: 8, min: 2, max: 4 } },
    { id: 'oinker', name: 'Oinker', like: 'pig', scale: 2 },
    { id: 'cluck', name: 'Cluck', like: 'chicken', damage: 2, spawn: { weight: 3, dimension: 'end' } },
  ],
  effects: [{ id: 'sizzle', name: 'Sizzle', color: '#ff6a00', harmful: true, every: 10, do: [{ action: 'ignite', seconds: 1 }] }],
  tool_materials: [{ id: 'ruby', level: 'diamond', durability: 1800, speed: 8.5, attack_bonus: 3.5, enchantability: 14, repair: 'ruby' }],
  armor_materials: [{ id: 'ruby', durability: 30, helmet: 3, chestplate: 8, leggings: 6, boots: 3, toughness: 2, knockback_resistance: 0.1, enchantability: 12, repair: 'ruby', look: 'diamond' }],
  recipes: [
    { shaped: ['X', 'X', '/'], key: { X: 'ruby', '/': 'minecraft:stick' }, result: 'ruby_sword' },
    { shaped: ['XXX', 'XXX', 'XXX'], key: { X: 'ruby' }, result: 'ruby_block' },
    { shaped: ['PP', 'PP'], key: { P: '#minecraft:planks' }, result: 'layer_log', count: 4 },
    { shapeless: ['ruby_block'], result: 'ruby', count: 9 },
    { shapeless: ['minecraft:bread', 'minecraft:cooked_beef', 'minecraft:blaze_powder'], result: 'spicy_taco', count: 2 },
    { smelt: 'ruby_ore', result: 'ruby', xp: 1.0 },
    { smelt: 'minecraft:rotten_flesh', result: 'minecraft:leather', blast: false },
  ],
  ores: [
    { block: 'ruby_ore', size: 6, per_chunk: 6, min_y: -48, max_y: 32 },
    { block: 'ruby_ore', size: 4, per_chunk: 10, min_y: 10, max_y: 110, dimension: 'nether' },
    { block: 'ruby_block', size: 3, per_chunk: 2, min_y: 20, max_y: 60, dimension: 'end' },
  ],
  commands: [
    { name: 'sethome', do: [{ action: 'save_position', name: 'home' }, { action: 'message', text: 'Home set' }] },
    { name: 'gohome', do: [{ action: 'teleport', to: 'saved', name: 'home', miss: [{ action: 'message', text: 'Use /sethome first', color: 'red' }] }] },
    { name: 'rubies', op: true, do: [{ action: 'give', item: 'ruby', count: 16 }] },
  ],
  keys: [
    { id: 'dash', name: 'Dash', key: 'r', do: [{ action: 'launch', forward: 1.5, up: 0.3 }] },
    { id: 'panic', name: 'Panic Button', key: 'f6', do: [{ action: 'heal', amount: 'full' }, { action: 'set_var', name: 'panics', value: 1 }] },
  ],
  hud: [
    { text: 'XYZ {x} {y} {z} facing {direction}', anchor: 'top_left' },
    { text: '{fps} fps', anchor: 'top_right', color: 'yellow', background: false },
    { text: 'HP {health}/{max_health} food {hunger} armor {armor} lvl {level} speed {speed}', anchor: 'bottom_left', color: '#ff5555' },
    { text: '{held} {durability}/{max_durability}', anchor: 'bottom_right', if: { holding: 'everything_wand' } },
    { text: '{target} {target_health}', anchor: 'top_center' },
    { text: 'Coins: {var:coins}', anchor: 'above_hotbar', dx: 0, dy: -4, if: { var: { name: 'coins', min: 1 }, not: { sneaking: true }, sprinting: false, in_water: false, health_above: 0, health_below: 999, wearing: ['ruby_helmet'] } },
  ],
  events: [
    { on: 'join', do: [{ action: 'message', text: 'Welcome {player}!' }] },
    { on: 'respawn', do: [{ action: 'effect', effect: 'minecraft:regeneration', seconds: 5 }] },
    { on: 'death', do: [{ action: 'message', text: '{player} fell', to: 'all' }] },
    { on: 'tick', every: 1, if: { holding: 'ruby_sword' }, do: [{ action: 'effect', effect: 'minecraft:strength', seconds: 3, hide_particles: true }] },
    { on: 'block_break', block: 'minecraft:diamond_ore', do: [{ action: 'chance', percent: 25, then: [{ action: 'give', item: 'ruby' }] }] },
    { on: 'block_break', blocks: ['#minecraft:logs', 'layer_log'], if: { holding: 'ruby_axe' }, do: [{ action: 'xp', points: 1 }] },
    { on: 'attack_block', block: 'minecraft:bedrock', do: [{ action: 'message', text: 'Nope', style: 'actionbar' }] },
    { on: 'use_block', block: 'minecraft:crafting_table', cancel: true, if: { sneaking: true }, do: [{ action: 'message', text: 'Sneaky' }] },
    { on: 'attack', entity: 'monster', do: [{ action: 'damage', amount: 2, who: 'target' }] },
    { on: 'kill', entity: 'minecraft:zombie', do: [{ action: 'add_var', name: 'coins', value: 1 }] },
    { on: 'hurt', source: 'fall', cancel: true, if: { wearing: 'ruby_boots' }, do: [{ action: 'particles', particle: 'cloud' }] },
  ],
};

const kitchenTextures = [
  ...KITCHEN_DEFINITION.items.map((item) => `textures/item/${item.id}.png`),
  ...KITCHEN_DEFINITION.mobs.filter((mob) => mob.egg !== false).map((mob) => `textures/item/${mob.id}_spawn_egg.png`),
  ...KITCHEN_DEFINITION.blocks.filter((block) => block.id !== 'layer_log').map((block) => `textures/block/${block.id}.png`),
  'textures/block/layer_log_top.png', 'textures/block/layer_log_side.png', 'textures/block/layer_log_bottom.png', 'icon.png',
];

export const KITCHEN_REPLY = `@@@ MOD
id: engine_test
name: Engine Test
description: Touches every part of the Shard engine.
@@@ FILE mod.json
${JSON.stringify(KITCHEN_DEFINITION, null, 2)}
${kitchenTextures.map((path, index) => `@@@ TEXTURE ${path}\n${flat('#' + ((index * 2654435761) >>> 8).toString(16).padStart(6, '0').slice(0, 6))}`).join('')}@@@ NOTES
Everything, all at once.
@@@ END
`;
