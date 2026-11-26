// A complete, small mod in Shard AI's reply format.
//
// It does three jobs: it is the worked example inside the model's instructions,
// the sample shown in the app before you make your first mod, and a test
// fixture (test/pipeline.test.js builds it with Gradle when a JDK is around).
// It has been compiled and booted on a Minecraft 26.3 server. If you change
// it, run the tests.

export const EXAMPLE_IDEA =
  'A storm crystal ore that drops storm shards, and a storm staff crafted from them that calls lightning where I look.';

export const EXAMPLE_REPLY = String.raw`@@@ MOD
id: storm_crystal
name: Storm Crystal
description: Mine storm ore for shards and craft a staff that calls lightning where you look.
@@@ FILE src/main/java/com/shard/stormcrystal/StormCrystal.java
package com.shard.stormcrystal;

import java.util.function.Function;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.material.MapColor;

public class StormCrystal implements ModInitializer {
    public static final String MOD_ID = "storm_crystal";

    public static final Block STORM_ORE = registerBlock("storm_ore",
            properties -> new DropExperienceBlock(UniformInt.of(2, 5), properties),
            BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(3.0f, 3.0f).requiresCorrectToolForDrops());

    public static final Item STORM_SHARD = registerItem("storm_shard", Item::new, new Item.Properties());
    public static final Item STORM_STAFF = registerItem("storm_staff", StormStaffItem::new,
            new Item.Properties().stacksTo(1).durability(128).rarity(Rarity.RARE));

    public static final ResourceKey<PlacedFeature> ORE_STORM =
            ResourceKey.create(Registries.PLACED_FEATURE, id("ore_storm"));

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    private static Item registerItem(String name, Function<Item.Properties, Item> factory, Item.Properties properties) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id(name));
        return Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties.setId(key)));
    }

    private static Block registerBlock(String name, Function<BlockBehaviour.Properties, Block> factory, BlockBehaviour.Properties properties) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id(name));
        Block block = Registry.register(BuiltInRegistries.BLOCK, key, factory.apply(properties.setId(key)));
        registerItem(name, itemProperties -> new BlockItem(block, itemProperties), new Item.Properties().useBlockDescriptionPrefix());
        return block;
    }

    @Override
    public void onInitialize() {
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(output -> output.accept(STORM_SHARD));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT).register(output -> output.accept(STORM_STAFF));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(output -> output.accept(STORM_ORE));

        BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.UNDERGROUND_ORES, ORE_STORM);
    }
}
@@@ FILE src/main/java/com/shard/stormcrystal/StormStaffItem.java
package com.shard.stormcrystal;

import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class StormStaffItem extends Item {
    private static final double RANGE = 48.0;
    private static final int COOLDOWN_TICKS = 60;

    public StormStaffItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        // Game logic runs on the server only; the client just plays the swing.
        if (level instanceof ServerLevel serverLevel) {
            Vec3 eye = player.getEyePosition();
            Vec3 reach = eye.add(player.getLookAngle().scale(RANGE));
            BlockHitResult hit = level.clip(new ClipContext(eye, reach, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.MISS) {
                player.sendOverlayMessage(Component.translatable("item.storm_crystal.storm_staff.too_far"));
                return InteractionResult.FAIL;
            }
            LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(serverLevel, EntitySpawnReason.TRIGGERED);
            if (bolt != null) {
                bolt.snapTo(hit.getLocation());
                serverLevel.addFreshEntity(bolt);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 1.0f, 1.0f);
            stack.hurtAndBreak(1, player, hand);
            player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
        lines.accept(Component.translatable("item.storm_crystal.storm_staff.tooltip"));
    }
}
@@@ FILE src/client/java/com/shard/stormcrystal/StormCrystalClient.java
package com.shard.stormcrystal;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

public class StormCrystalClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        // Small status line above the hotbar while the staff is in hand.
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, StormCrystal.id("staff_status"), (graphics, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.gui.hud.isHidden()) return;
            ItemStack held = mc.player.getMainHandItem();
            if (!held.is(StormCrystal.STORM_STAFF)) return;
            boolean ready = !mc.player.getCooldowns().isOnCooldown(held);
            Component text = Component.translatable(ready ? "hud.storm_crystal.ready" : "hud.storm_crystal.charging");
            graphics.centeredText(mc.font, text, graphics.guiWidth() / 2, graphics.guiHeight() - 62, ready ? 0xFF8FD3FF : 0xFFAAAAAA);
        });
    }
}
@@@ FILE src/main/resources/assets/storm_crystal/lang/en_us.json
{
  "item.storm_crystal.storm_shard": "Storm Shard",
  "item.storm_crystal.storm_staff": "Storm Staff",
  "item.storm_crystal.storm_staff.tooltip": "Right-click to call lightning where you look",
  "item.storm_crystal.storm_staff.too_far": "Nothing in range to strike",
  "block.storm_crystal.storm_ore": "Storm Ore",
  "hud.storm_crystal.ready": "Storm Staff ready",
  "hud.storm_crystal.charging": "Storm Staff charging..."
}
@@@ FILE src/main/resources/assets/storm_crystal/items/storm_shard.json
{ "model": { "type": "minecraft:model", "model": "storm_crystal:item/storm_shard" } }
@@@ FILE src/main/resources/assets/storm_crystal/items/storm_staff.json
{ "model": { "type": "minecraft:model", "model": "storm_crystal:item/storm_staff" } }
@@@ FILE src/main/resources/assets/storm_crystal/items/storm_ore.json
{ "model": { "type": "minecraft:model", "model": "storm_crystal:block/storm_ore" } }
@@@ FILE src/main/resources/assets/storm_crystal/models/item/storm_shard.json
{ "parent": "minecraft:item/generated", "textures": { "layer0": "storm_crystal:item/storm_shard" } }
@@@ FILE src/main/resources/assets/storm_crystal/models/item/storm_staff.json
{ "parent": "minecraft:item/handheld", "textures": { "layer0": "storm_crystal:item/storm_staff" } }
@@@ FILE src/main/resources/assets/storm_crystal/models/block/storm_ore.json
{ "parent": "minecraft:block/cube_all", "textures": { "all": "storm_crystal:block/storm_ore" } }
@@@ FILE src/main/resources/assets/storm_crystal/blockstates/storm_ore.json
{ "variants": { "": { "model": "storm_crystal:block/storm_ore" } } }
@@@ FILE src/main/resources/data/storm_crystal/recipe/storm_staff.json
{
  "type": "minecraft:crafting_shaped",
  "category": "equipment",
  "key": { "S": "storm_crystal:storm_shard", "/": "minecraft:stick" },
  "pattern": [" SS", " /S", "/  "],
  "result": { "id": "storm_crystal:storm_staff" }
}
@@@ FILE src/main/resources/data/storm_crystal/loot_table/blocks/storm_ore.json
{
  "type": "minecraft:block",
  "pools": [
    {
      "rolls": 1,
      "entries": [
        {
          "type": "minecraft:alternatives",
          "children": [
            { "type": "minecraft:item", "condition": "minecraft:tool/can_silk_touch", "name": "storm_crystal:storm_ore" },
            {
              "type": "minecraft:item",
              "name": "storm_crystal:storm_shard",
              "modifier": [
                { "type": "minecraft:set_count", "count": { "type": "minecraft:uniform", "min": 1, "max": 2 } },
                { "type": "minecraft:apply_bonus", "enchantment": "minecraft:fortune", "formula": "minecraft:ore_drops" },
                { "type": "minecraft:explosion_decay" }
              ]
            }
          ]
        }
      ]
    }
  ]
}
@@@ FILE src/main/resources/data/minecraft/tags/block/mineable/pickaxe.json
{ "values": ["storm_crystal:storm_ore"] }
@@@ FILE src/main/resources/data/minecraft/tags/block/needs_iron_tool.json
{ "values": ["storm_crystal:storm_ore"] }
@@@ FILE src/main/resources/data/storm_crystal/worldgen/feature/ore_storm.json
{
  "type": "minecraft:ore",
  "size": 5,
  "discard_chance_on_air_exposure": 0.0,
  "targets": [
    { "state": "storm_crystal:storm_ore", "target": { "predicate_type": "minecraft:tag_match", "tag": "minecraft:stone_ore_replaceables" } },
    { "state": "storm_crystal:storm_ore", "target": { "predicate_type": "minecraft:tag_match", "tag": "minecraft:deepslate_ore_replaceables" } }
  ]
}
@@@ FILE src/main/resources/data/storm_crystal/worldgen/placed_feature/ore_storm.json
{
  "feature": "storm_crystal:ore_storm",
  "placement": [
    { "type": "minecraft:count", "count": 8 },
    { "type": "minecraft:in_square" },
    { "type": "minecraft:height_range", "height": { "type": "minecraft:uniform", "min_inclusive": { "absolute": -32 }, "max_inclusive": { "absolute": 48 } } },
    { "type": "minecraft:biome" }
  ]
}
@@@ TEXTURE src/main/resources/assets/storm_crystal/textures/item/storm_shard.png
. = transparent
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
d = #e8fbff
---
................
..........aa....
.........acda...
........acdca...
.......acdcba...
......acdcbba...
.....acdcbba....
....acdcbba.....
...acdcbba......
...acccba.......
..acbbba........
..abbba.........
..abba..........
...aa...........
................
................
@@@ TEXTURE src/main/resources/assets/storm_crystal/textures/item/storm_staff.png
. = transparent
k = #2b1d0e
w = #6b4423
l = #9c6b3a
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
d = #e8fbff
y = #ffe066
---
.............y..
..........aa....
.........acda.y.
........acdcba..
........adccba..
........acbbba..
.......kwaaaa...
......kwl.......
.....kwl........
....kwl.........
...kwl..........
..kwl...........
.kwl............
.kk.............
................
................
@@@ TEXTURE src/main/resources/assets/storm_crystal/textures/block/storm_ore.png
s = #7d7d7d
t = #8f8f8f
u = #6a6a6a
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
---
sstsssusstssstss
stssbcssssusssts
ssuabbcsstsssuss
tsssabssssbcssss
ssssssstsabbcsts
sussstsssuabssss
sstssssussssstss
ssbcssstsssssssu
sabbcsssssstssss
ssabssusssbcssts
tsssssssssabbcss
ssstsbcsstsabsss
sussabbcssssssus
ssssuabsssstssss
stssssssusssssts
sssstsssssssusss
@@@ TEXTURE src/main/resources/assets/storm_crystal/icon.png
n = #101a33
m = #18274d
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
d = #e8fbff
y = #ffe066
---
nnnnnnnnnnnnnnnn
nmmmmmmmmmmyymmn
nmmmmmmmmaaymmmn
nmmmmmmmacdammmn
nmmmmmmacdcammmn
nmmmmmacdcbammmn
nmmmmacdcbbammmn
nmmmacdcbbammmmn
nmmacdcbbammmmmn
nmmacccbammmmmmn
nmacbbbammmmmmmn
nmabbbammmymmmmn
nmabbammmyymmmmn
nmmaammmmymmmmmn
nmmmmmmmmmmmmmmn
nnnnnnnnnnnnnnnn
@@@ NOTES
**Find it:** Storm Ore generates underground in the Overworld between Y -32 and Y 48. Mine it with an iron pickaxe or better to get Storm Shards.

**Craft it:** Storm Staff = 3 Storm Shards in the top-right corner over 2 sticks on the diagonal.

**Use it:** Hold the staff and right-click to strike lightning on the block you are looking at (up to 48 blocks away). It has a 3 second cooldown and 128 uses.

In creative mode the items are in the Ingredients, Combat and Natural Blocks tabs.
@@@ END
`;
