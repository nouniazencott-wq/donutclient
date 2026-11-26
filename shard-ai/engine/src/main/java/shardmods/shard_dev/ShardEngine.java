package shardmods.shard_dev;

import static shardmods.shard_dev.Json.arr;
import static shardmods.shard_dev.Json.bool;
import static shardmods.shard_dev.Json.has;
import static shardmods.shard_dev.Json.integer;
import static shardmods.shard_dev.Json.num;
import static shardmods.shard_dev.Json.obj;
import static shardmods.shard_dev.Json.str;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import io.netty.buffer.ByteBuf;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectionContext;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Shard engine.
 *
 * A mod made by Shard AI is this pre-compiled engine plus one file,
 * shard_mod.json, that describes the mod: its items, blocks, mobs, commands,
 * keys, HUD and what happens when. The engine reads that description at start-up
 * and builds the mod from it, so making a mod never needs a Java compiler.
 *
 * Each generated mod carries its own copy of these classes, renamed into its own
 * package (shardmods.<mod id>), which is also how the engine knows its mod id.
 */
public final class ShardEngine implements ModInitializer {
    public static final String MOD_ID = ownModId();
    static final Logger LOG = LoggerFactory.getLogger("shard/" + MOD_ID);

    static JsonObject DEF = new JsonObject();
    /** True for cheat mods: nothing in the mod acts outside the player's own single-player world. */
    static boolean LOCKED;
    static final Set<String> OWN_ITEMS = new HashSet<>();
    static final Set<String> OWN_BLOCKS = new HashSet<>();
    static final Set<String> OWN_MOBS = new HashSet<>();
    static final Set<String> OWN_EFFECTS = new HashSet<>();
    /** Mob id -> its type, and the vanilla mob it looks like (the client picks the renderer from this). */
    static final Map<String, EntityType<? extends Mob>> MOB_TYPES = new LinkedHashMap<>();
    static final Map<String, String> MOB_LIKE = new LinkedHashMap<>();
    static final Map<String, JsonObject> MOB_DEFS = new HashMap<>();
    static final List<Item> ALL_ITEMS = new ArrayList<>();
    static int problems;

    static AttachmentType<Map<String, Double>> VARS;
    private static AttachmentType<Map<String, String>> PLACES;
    private static final Map<String, List<JsonObject>> EVENTS = new HashMap<>();
    private static final Map<UUID, Long> LAST_KEY = new HashMap<>();
    private static boolean itemTickers;
    private static boolean loaded;

    /** Client to server: "key number N of this mod was pressed". */
    public record KeyPayload(int index) implements CustomPacketPayload {
        public static final Type<KeyPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MOD_ID, "key"));
        public static final StreamCodec<RegistryFriendlyByteBuf, KeyPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, KeyPayload::index, KeyPayload::new);

        @Override
        public Type<KeyPayload> type() {
            return TYPE;
        }
    }

    private static String ownModId() {
        String name = ShardEngine.class.getPackageName();
        return name.substring(name.lastIndexOf('.') + 1);
    }

    static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    static void problem(String what, Throwable error) {
        if (problems++ < 40) LOG.warn("Problem in {}: {}", what, error.toString());
    }

    @Override
    public void onInitialize() {
        if (loaded) return;
        loaded = true;
        JsonObject def = read();
        if (def == null) {
            LOG.error("{} has no readable shard_mod.json, so it adds nothing.", MOD_ID);
            return;
        }
        DEF = def;
        LOCKED = bool(def, "single_player_only", false);

        VARS = AttachmentRegistry.<Map<String, Double>>builder()
                .persistent(Codec.unboundedMap(Codec.STRING, Codec.DOUBLE))
                .copyOnDeath()
                .syncWith(ByteBufCodecs.<ByteBuf, String, Double, Map<String, Double>>map(HashMap::new, ByteBufCodecs.STRING_UTF8, ByteBufCodecs.DOUBLE), AttachmentSyncPredicate.targetOnly())
                .buildAndRegister(id("vars"));
        PLACES = AttachmentRegistry.<Map<String, String>>builder()
                .persistent(Codec.unboundedMap(Codec.STRING, Codec.STRING))
                .copyOnDeath()
                .buildAndRegister(id("places"));

        for (JsonElement e : arr(def, "items")) OWN_ITEMS.add(str(e.getAsJsonObject(), "id", ""));
        for (JsonElement e : arr(def, "blocks")) {
            OWN_BLOCKS.add(str(e.getAsJsonObject(), "id", ""));
            OWN_ITEMS.add(str(e.getAsJsonObject(), "id", ""));
        }
        for (JsonElement e : arr(def, "mobs")) {
            OWN_MOBS.add(str(e.getAsJsonObject(), "id", ""));
            if (bool(e.getAsJsonObject(), "egg", true)) OWN_ITEMS.add(str(e.getAsJsonObject(), "id", "") + "_spawn_egg");
        }
        for (JsonElement e : arr(def, "effects")) OWN_EFFECTS.add(str(e.getAsJsonObject(), "id", ""));

        step("effects", ShardEngine::registerEffects);
        step("blocks", ShardEngine::registerBlocks);
        step("mobs", ShardEngine::registerMobs);
        step("items", ShardEngine::registerItems);
        step("creative tab", ShardEngine::registerTab);
        step("ores", ShardEngine::registerOres);
        step("commands", ShardEngine::registerCommands);
        step("events", ShardEngine::registerEvents);
        step("keys", ShardEngine::registerKeys);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            Actions.forget();
            LAST_KEY.clear();
        });
        if (System.getProperty("shard.selftest") != null) ServerLifecycleEvents.SERVER_STARTED.register(SelfTest::run);
        LOG.info("{} loaded: {} items, {} blocks, {} mobs{}", MOD_ID, arr(def, "items").size(), arr(def, "blocks").size(), arr(def, "mobs").size(), LOCKED ? " (single-player only)" : "");
    }

    private static void step(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            problems++;
            LOG.error("Could not set up " + what, error);
        }
    }

    private static JsonObject read() {
        try {
            Optional<Path> path = FabricLoader.getInstance().getModContainer(MOD_ID).flatMap(mod -> mod.findPath("shard_mod.json"));
            if (path.isEmpty()) return null;
            return JsonParser.parseString(Files.readString(path.get())).getAsJsonObject();
        } catch (Exception error) {
            LOG.error("shard_mod.json could not be read", error);
            return null;
        }
    }

    // ---- per-player numbers and saved places -------------------------------------------

    static double getVar(ServerPlayer player, String name) {
        if (VARS == null) return 0;
        Map<String, Double> vars = player.getAttached(VARS);
        return vars == null ? 0 : vars.getOrDefault(name, 0.0);
    }

    static void setVar(ServerPlayer player, String name, double value) {
        if (VARS == null || name.isEmpty()) return;
        Map<String, Double> vars = new HashMap<>(player.getAttachedOrElse(VARS, Map.of()));
        if (value == 0) vars.remove(name);
        else vars.put(name, value);
        player.setAttached(VARS, vars);
    }

    static void savePosition(ServerPlayer player, String name) {
        Map<String, String> places = new HashMap<>(player.getAttachedOrElse(PLACES, Map.of()));
        places.put(name, player.level().dimension().identifier() + "|" + player.getX() + "|" + player.getY() + "|" + player.getZ() + "|" + player.getYRot() + "|" + player.getXRot());
        player.setAttached(PLACES, places);
    }

    static boolean teleportToSaved(ServerPlayer player, String name) {
        String saved = player.getAttachedOrElse(PLACES, Map.<String, String>of()).get(name);
        if (saved == null) return false;
        try {
            String[] parts = saved.split("\\|");
            ServerLevel level = player.level().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(parts[0])));
            if (level == null) return false;
            player.teleportTo(level, Double.parseDouble(parts[1]), Double.parseDouble(parts[2]), Double.parseDouble(parts[3]), Set.of(), Float.parseFloat(parts[4]), Float.parseFloat(parts[5]), false);
            player.resetFallDistance();
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    // ---- content -------------------------------------------------------------------------

    private static void registerEffects() {
        for (JsonElement element : arr(DEF, "effects")) {
            JsonObject def = element.getAsJsonObject();
            Integer color = Actions.color(str(def, "color", "#ffffff"));
            MobEffect effect = new EngineEffect(bool(def, "harmful", false) ? MobEffectCategory.HARMFUL : MobEffectCategory.BENEFICIAL,
                    color == null ? 0xFFFFFF : color, integer(def, "every", 20), arr(def, "do"));
            Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT, id(str(def, "id", "effect")), effect);
        }
    }

    private static SoundType sound(String name) {
        return switch (name) {
            case "metal" -> SoundType.METAL;
            case "wood" -> SoundType.WOOD;
            case "glass" -> SoundType.GLASS;
            case "wool" -> SoundType.WOOL;
            case "sand" -> SoundType.SAND;
            case "gravel", "dirt" -> SoundType.GRAVEL;
            case "grass" -> SoundType.GRASS;
            case "snow" -> SoundType.SNOW;
            case "slime" -> SoundType.SLIME_BLOCK;
            default -> SoundType.STONE;
        };
    }

    private static void registerBlocks() {
        for (JsonElement element : arr(DEF, "blocks")) {
            JsonObject def = element.getAsJsonObject();
            String name = str(def, "id", "");
            ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id(name));
            float hardness = (float) Math.max(0, num(def, "hardness", 2));
            BlockBehaviour.Properties properties = BlockBehaviour.Properties.of().setId(key)
                    .strength(hardness, (float) num(def, "resistance", hardness * 2))
                    .sound(sound(str(def, "sound", "stone")));
            if (bool(def, "requires_tool", "pickaxe".equals(str(def, "tool", "")))) properties.requiresCorrectToolForDrops();
            int light = Math.max(0, Math.min(integer(def, "light", 0), 15));
            if (light > 0) properties.lightLevel(state -> light);
            if (has(def, "slippery")) properties.friction((float) Math.min(Math.max(num(def, "slippery", 0.6), 0.4), 1.0));
            if (has(def, "speed")) properties.speedFactor((float) Math.min(Math.max(num(def, "speed", 1), 0.1), 2.0));
            if (has(def, "jump")) properties.jumpFactor((float) Math.min(Math.max(num(def, "jump", 1), 0.1), 3.0));
            if ("nothing".equals(str(def, "drops", ""))) properties.noLootTable();
            JsonArray xp = arr(def, "xp");
            Block block = Registry.register(BuiltInRegistries.BLOCK, key, new EngineBlock(def,
                    xp.size() == 2 ? UniformInt.of(xp.get(0).getAsInt(), Math.max(xp.get(0).getAsInt(), xp.get(1).getAsInt())) : ConstantInt.of(0), properties));
            ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id(name));
            ALL_ITEMS.add(Registry.register(BuiltInRegistries.ITEM, itemKey, new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix())));
        }
    }

    private static Predicate<BiomeSelectionContext> biomes(String dimension) {
        return switch (dimension) {
            case "nether" -> BiomeSelectors.foundInTheNether();
            case "end" -> BiomeSelectors.foundInTheEnd();
            default -> BiomeSelectors.foundInOverworld();
        };
    }

    private static <T extends Mob> void mob(JsonObject def, EntityType.EntityFactory<T> factory, MobCategory category, float width, float height, AttributeSupplier.Builder attributes) {
        String name = str(def, "id", "");
        ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, id(name));
        EntityType<T> type = Registry.register(BuiltInRegistries.ENTITY_TYPE, key, EntityType.Builder.of(factory, category).sized(width, height).clientTrackingRange(8).build(key));
        if (has(def, "health")) attributes.add(Attributes.MAX_HEALTH, Math.min(Math.max(num(def, "health", 20), 1), 1024));
        if (has(def, "damage")) attributes.add(Attributes.ATTACK_DAMAGE, Math.min(Math.max(num(def, "damage", 3), 0), 200));
        if (has(def, "speed")) attributes.add(Attributes.MOVEMENT_SPEED, Math.min(Math.max(num(def, "speed", 0.25), 0.05), 1.0));
        if (has(def, "scale")) attributes.add(Attributes.SCALE, Math.min(Math.max(num(def, "scale", 1), 0.2), 6));
        if (has(def, "knockback_resistance")) attributes.add(Attributes.KNOCKBACK_RESISTANCE, Math.min(Math.max(num(def, "knockback_resistance", 0), 0), 1));
        FabricDefaultAttributeRegistry.register(type, attributes);
        MOB_TYPES.put(name, type);
        MOB_LIKE.put(name, str(def, "like", "zombie"));
        MOB_DEFS.put(name, def);
        JsonObject spawn = obj(def, "spawn");
        if (spawn != null) {
            int min = Math.max(1, integer(spawn, "min", 1));
            BiomeModifications.addSpawn(biomes(str(spawn, "dimension", "overworld")), category, type,
                    Math.max(1, Math.min(integer(spawn, "weight", 10), 100)), min, Math.max(min, Math.min(integer(spawn, "max", 2), 8)));
        }
    }

    private static void registerMobs() {
        for (JsonElement element : arr(DEF, "mobs")) {
            JsonObject def = element.getAsJsonObject();
            switch (str(def, "like", "zombie")) {
                case "husk" -> ShardEngine.<Husk>mob(def, Husk::new, MobCategory.MONSTER, 0.6f, 1.95f, Zombie.createAttributes());
                case "skeleton" -> ShardEngine.<Skeleton>mob(def, Skeleton::new, MobCategory.MONSTER, 0.6f, 1.99f, AbstractSkeleton.createAttributes());
                case "spider" -> ShardEngine.<Spider>mob(def, Spider::new, MobCategory.MONSTER, 1.4f, 0.9f, Spider.createAttributes());
                case "creeper" -> ShardEngine.<Creeper>mob(def, Creeper::new, MobCategory.MONSTER, 0.6f, 1.7f, Creeper.createAttributes());
                case "cow" -> ShardEngine.<Cow>mob(def, Cow::new, MobCategory.CREATURE, 0.9f, 1.4f, Cow.createAttributes());
                case "pig" -> ShardEngine.<Pig>mob(def, Pig::new, MobCategory.CREATURE, 0.9f, 0.9f, Pig.createAttributes());
                case "chicken" -> ShardEngine.<Chicken>mob(def, Chicken::new, MobCategory.CREATURE, 0.4f, 0.7f, Chicken.createAttributes());
                default -> ShardEngine.<Zombie>mob(def, Zombie::new, MobCategory.MONSTER, 0.6f, 1.95f, Zombie.createAttributes());
            }
        }
    }

    private static TagKey<Item> repairTag(String materialId) {
        return TagKey.create(Registries.ITEM, id("repairs_" + materialId));
    }

    private static ToolMaterial toolMaterial(String name) {
        for (JsonElement element : arr(DEF, "tool_materials")) {
            JsonObject def = element.getAsJsonObject();
            if (!name.equals(str(def, "id", ""))) continue;
            TagKey<Block> incorrect = switch (str(def, "level", "iron")) {
                case "wood" -> BlockTags.INCORRECT_FOR_WOODEN_TOOL;
                case "stone" -> BlockTags.INCORRECT_FOR_STONE_TOOL;
                case "diamond" -> BlockTags.INCORRECT_FOR_DIAMOND_TOOL;
                case "netherite" -> BlockTags.INCORRECT_FOR_NETHERITE_TOOL;
                default -> BlockTags.INCORRECT_FOR_IRON_TOOL;
            };
            return new ToolMaterial(incorrect, Math.max(1, integer(def, "durability", 500)), (float) num(def, "speed", 6), (float) num(def, "attack_bonus", 2),
                    Math.max(1, integer(def, "enchantability", 12)), repairTag(name));
        }
        return switch (name) {
            case "wood" -> ToolMaterial.WOOD;
            case "stone" -> ToolMaterial.STONE;
            case "copper" -> ToolMaterial.COPPER;
            case "gold" -> ToolMaterial.GOLD;
            case "diamond" -> ToolMaterial.DIAMOND;
            case "netherite" -> ToolMaterial.NETHERITE;
            default -> ToolMaterial.IRON;
        };
    }

    private static ArmorMaterial armorMaterial(String name) {
        for (JsonElement element : arr(DEF, "armor_materials")) {
            JsonObject def = element.getAsJsonObject();
            if (!name.equals(str(def, "id", ""))) continue;
            ResourceKey<EquipmentAsset> look = switch (str(def, "look", "iron")) {
                case "leather" -> EquipmentAssets.LEATHER;
                case "copper" -> EquipmentAssets.COPPER;
                case "chainmail" -> EquipmentAssets.CHAINMAIL;
                case "gold" -> EquipmentAssets.GOLD;
                case "diamond" -> EquipmentAssets.DIAMOND;
                case "netherite" -> EquipmentAssets.NETHERITE;
                case "turtle" -> EquipmentAssets.TURTLE_SCUTE;
                default -> EquipmentAssets.IRON;
            };
            int chest = integer(def, "chestplate", 6);
            return new ArmorMaterial(Math.max(1, integer(def, "durability", 15)),
                    Map.of(ArmorType.HELMET, integer(def, "helmet", 2), ArmorType.CHESTPLATE, chest, ArmorType.LEGGINGS, integer(def, "leggings", 5),
                            ArmorType.BOOTS, integer(def, "boots", 2), ArmorType.BODY, chest),
                    Math.max(1, integer(def, "enchantability", 10)), SoundEvents.ARMOR_EQUIP_IRON, (float) num(def, "toughness", 0),
                    (float) num(def, "knockback_resistance", 0), repairTag(name), look);
        }
        return switch (name) {
            case "leather" -> net.minecraft.world.item.equipment.ArmorMaterials.LEATHER;
            case "gold" -> net.minecraft.world.item.equipment.ArmorMaterials.GOLD;
            case "diamond" -> net.minecraft.world.item.equipment.ArmorMaterials.DIAMOND;
            case "netherite" -> net.minecraft.world.item.equipment.ArmorMaterials.NETHERITE;
            default -> net.minecraft.world.item.equipment.ArmorMaterials.IRON;
        };
    }

    private static void registerItems() {
        for (JsonElement element : arr(DEF, "items")) {
            JsonObject def = element.getAsJsonObject();
            String name = str(def, "id", "");
            String type = str(def, "type", "item");
            ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id(name));
            Item.Properties properties = new Item.Properties().setId(key);
            String material = str(def, "material", "iron");
            switch (type) {
                case "sword" -> properties.sword(toolMaterial(material), (float) num(def, "attack_damage", 3), (float) num(def, "attack_speed", -2.4));
                case "pickaxe" -> properties.pickaxe(toolMaterial(material), (float) num(def, "attack_damage", 1), (float) num(def, "attack_speed", -2.8));
                case "axe" -> properties.axe(toolMaterial(material), (float) num(def, "attack_damage", 6), (float) num(def, "attack_speed", -3.1));
                case "shovel" -> properties.shovel(toolMaterial(material), (float) num(def, "attack_damage", 1.5), (float) num(def, "attack_speed", -3.0));
                case "hoe" -> properties.hoe(toolMaterial(material), (float) num(def, "attack_damage", -2), (float) num(def, "attack_speed", -1.0));
                case "helmet" -> properties.humanoidArmor(armorMaterial(material), ArmorType.HELMET);
                case "chestplate" -> properties.humanoidArmor(armorMaterial(material), ArmorType.CHESTPLATE);
                case "leggings" -> properties.humanoidArmor(armorMaterial(material), ArmorType.LEGGINGS);
                case "boots" -> properties.humanoidArmor(armorMaterial(material), ArmorType.BOOTS);
                default -> {
                    int durability = integer(def, "durability", 0);
                    if (durability > 0) properties.durability(durability);
                    else properties.stacksTo(Math.max(1, Math.min(integer(def, "max_stack", 64), 99)));
                }
            }
            JsonObject food = obj(def, "food");
            if (food != null) {
                FoodProperties.Builder builder = new FoodProperties.Builder().nutrition(Math.max(0, integer(food, "nutrition", 4))).saturationModifier((float) num(food, "saturation", 0.3));
                if (bool(food, "always_edible", false)) builder.alwaysEdible();
                Consumable.Builder consumable = Consumables.defaultFood();
                if (has(food, "eat_seconds")) consumable.consumeSeconds((float) Math.max(0.1, num(food, "eat_seconds", 1.6)));
                for (JsonElement entry : arr(food, "effects")) {
                    JsonObject given = entry.getAsJsonObject();
                    Optional<Holder.Reference<MobEffect>> effect = Actions.effect(str(given, "effect", ""));
                    if (effect.isEmpty()) continue;
                    consumable.onConsume(new ApplyStatusEffectsConsumeEffect(
                            new MobEffectInstance(effect.get(), (int) Math.round(num(given, "seconds", 10) * 20), Math.max(1, integer(given, "level", 1)) - 1),
                            (float) Math.min(Math.max(num(given, "chance", 1), 0), 1)));
                }
                properties.food(builder.build(), consumable.build());
            }
            switch (str(def, "rarity", "common")) {
                case "uncommon" -> properties.rarity(Rarity.UNCOMMON);
                case "rare" -> properties.rarity(Rarity.RARE);
                case "epic" -> properties.rarity(Rarity.EPIC);
                default -> {
                }
            }
            if (bool(def, "fireproof", false)) properties.fireResistant();
            if (bool(def, "glint", false)) properties.component(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            if (has(def, "held") || has(def, "worn")) itemTickers = true;
            ALL_ITEMS.add(Registry.register(BuiltInRegistries.ITEM, key, new EngineItem(def, properties)));
        }
        for (Map.Entry<String, EntityType<? extends Mob>> mob : MOB_TYPES.entrySet()) {
            if (!bool(MOB_DEFS.get(mob.getKey()), "egg", true)) continue;
            ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id(mob.getKey() + "_spawn_egg"));
            ALL_ITEMS.add(Registry.register(BuiltInRegistries.ITEM, key, new SpawnEggItem(new Item.Properties().setId(key).spawnEgg(mob.getValue()))));
        }
    }

    private static void registerTab() {
        if (ALL_ITEMS.isEmpty()) return;
        ResourceKey<CreativeModeTab> key = ResourceKey.create(Registries.CREATIVE_MODE_TAB, id("main"));
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, key, FabricCreativeModeTab.builder()
                .title(Component.translatable("itemGroup." + MOD_ID + ".main"))
                .icon(() -> new ItemStack(ALL_ITEMS.get(0)))
                .displayItems((parameters, output) -> ALL_ITEMS.forEach(output::accept))
                .build());
    }

    private static void registerOres() {
        JsonArray ores = arr(DEF, "ores");
        for (int i = 0; i < ores.size(); i++) {
            ResourceKey<PlacedFeature> key = ResourceKey.create(Registries.PLACED_FEATURE, id("ore_" + i));
            BiomeModifications.addFeature(biomes(str(ores.get(i).getAsJsonObject(), "dimension", "overworld")), GenerationStep.Decoration.UNDERGROUND_ORES, key);
        }
    }

    // ---- commands, keys, events ------------------------------------------------------------

    private static void registerCommands() {
        JsonArray commands = arr(DEF, "commands");
        if (commands.isEmpty()) return;
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> {
            for (JsonElement element : commands) {
                JsonObject def = element.getAsJsonObject();
                String name = str(def, "name", "").toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_]", "");
                if (name.isEmpty()) continue;
                var command = Commands.literal(name);
                if (bool(def, "op", false)) command = command.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
                dispatcher.register(command.executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    if (!Lock.open(player.level())) {
                        context.getSource().sendFailure(Component.literal("This only works in single-player."));
                        return 0;
                    }
                    return Actions.run(arr(def, "do"), Ctx.of(player)) ? 1 : 0;
                }));
            }
        });
    }

    private static void registerKeys() {
        PayloadTypeRegistry.serverboundPlay().register(KeyPayload.TYPE, KeyPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(KeyPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            JsonArray keys = arr(DEF, "keys");
            if (payload.index() < 0 || payload.index() >= keys.size() || !Lock.open(player.level())) return;
            long now = player.level().getGameTime();
            Long last = LAST_KEY.put(player.getUUID(), now);
            if (last != null && now - last < 2) return;
            Actions.run(arr(keys.get(payload.index()).getAsJsonObject(), "do"), Ctx.of(player));
        });
    }

    private static boolean fire(String type, Ctx ctx, Predicate<JsonObject> filter) {
        List<JsonObject> events = EVENTS.get(type);
        if (events == null || !Lock.open(ctx.level)) return false;
        boolean cancel = false;
        for (JsonObject event : events) {
            if (!filter.test(event) || !Actions.test(obj(event, "if"), ctx)) continue;
            Actions.run(arr(event, "do"), ctx.fork());
            cancel |= bool(event, "cancel", false);
        }
        return cancel;
    }

    private static boolean blockFilter(JsonObject event, BlockState state) {
        return (!has(event, "block") || Actions.blockMatches(state, str(event, "block", ""))) && Actions.blockMatchesAny(state, arr(event, "blocks"));
    }

    private static boolean sourceMatches(DamageSource source, String wanted) {
        return switch (wanted) {
            case "fall" -> source.is(DamageTypeTags.IS_FALL);
            case "fire" -> source.is(DamageTypeTags.IS_FIRE);
            case "explosion" -> source.is(DamageTypeTags.IS_EXPLOSION);
            case "drowning" -> source.is(DamageTypeTags.IS_DROWNING);
            case "mob" -> source.getEntity() instanceof LivingEntity;
            default -> true;
        };
    }

    private static void registerEvents() {
        for (JsonElement element : arr(DEF, "events")) {
            JsonObject event = element.getAsJsonObject();
            EVENTS.computeIfAbsent(str(event, "on", ""), key -> new ArrayList<>()).add(event);
        }

        ServerTickEvents.END_SERVER_TICK.register(ShardEngine::tick);
        ServerPlayerEvents.JOIN.register(player -> fire("join", Ctx.of(player), event -> true));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> fire("respawn", Ctx.of(newPlayer), event -> true));

        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!(player instanceof ServerPlayer serverPlayer)) return;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.block = pos;
            ctx.point = Vec3.atCenterOf(pos);
            ctx.stack = player.getMainHandItem();
            fire("block_break", ctx, event -> blockFilter(event, state));
            if (state.getBlock() instanceof EngineBlock block && has(block.def, "on_break")) Actions.run(arr(block.def, "on_break"), ctx.fork());
        });

        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (!(player instanceof ServerPlayer serverPlayer) || !EVENTS.containsKey("attack_block")) return InteractionResult.PASS;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.block = pos;
            ctx.point = Vec3.atCenterOf(pos);
            ctx.stack = player.getItemInHand(hand);
            BlockState state = level.getBlockState(pos);
            fire("attack_block", ctx, event -> blockFilter(event, state));
            return InteractionResult.PASS;
        });

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!(player instanceof ServerPlayer serverPlayer) || hand != InteractionHand.MAIN_HAND || !EVENTS.containsKey("use_block")) return InteractionResult.PASS;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.block = hit.getBlockPos();
            ctx.point = hit.getLocation();
            ctx.stack = player.getItemInHand(hand);
            BlockState state = level.getBlockState(hit.getBlockPos());
            return fire("use_block", ctx, event -> blockFilter(event, state)) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        });

        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(player instanceof ServerPlayer serverPlayer) || !EVENTS.containsKey("attack")) return InteractionResult.PASS;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.target = entity;
            ctx.stack = player.getItemInHand(hand);
            fire("attack", ctx, event -> Actions.entityMatches(entity, str(event, "entity", "")));
            return InteractionResult.PASS;
        });

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity.level() instanceof ServerLevel level)) return;
            ServerPlayer killer = source.getEntity() instanceof ServerPlayer player ? player : null;
            if (entity instanceof ServerPlayer dead) fire("death", Ctx.of(dead), event -> true);
            if (killer != null) {
                Ctx ctx = Ctx.of(killer);
                ctx.target = entity;
                ctx.point = entity.position();
                ctx.stack = killer.getMainHandItem();
                fire("kill", ctx, event -> Actions.entityMatches(entity, str(event, "entity", "")));
            }
            for (Map.Entry<String, EntityType<? extends Mob>> mob : MOB_TYPES.entrySet()) {
                JsonObject def = MOB_DEFS.get(mob.getKey());
                if (entity.getType() != mob.getValue() || !has(def, "on_death")) continue;
                Ctx ctx = new Ctx(level, killer, killer != null ? killer : entity);
                ctx.target = entity;
                ctx.point = entity.position();
                Actions.run(arr(def, "on_death"), ctx);
            }
        });

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer player) || !Lock.open(player.level())) return true;
            // "god" is a cheat-only action, so this number can only be set in a locked mod.
            if (LOCKED && getVar(player, "god") != 0) return false;
            if (!EVENTS.containsKey("hurt")) return true;
            Ctx ctx = Ctx.of(player);
            ctx.target = source.getEntity();
            return !fire("hurt", ctx, event -> sourceMatches(source, str(event, "source", "any")));
        });
    }

    private static void tickItem(ServerPlayer player, ItemStack stack, String slot, long now) {
        if (!(stack.getItem() instanceof EngineItem item)) return;
        JsonObject ticker = obj(item.def, slot);
        if (ticker == null || now % Math.max(1, integer(ticker, "every", 20)) != 0) return;
        Ctx ctx = Ctx.of(player);
        ctx.stack = stack;
        Actions.run(arr(ticker, "do"), ctx);
    }

    private static void tick(MinecraftServer server) {
        Actions.tick(server);
        List<JsonObject> tickEvents = EVENTS.get("tick");
        if ((tickEvents == null && !itemTickers) || !Lock.open(server)) return;
        long now = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive()) continue;
            if (tickEvents != null) {
                for (JsonObject event : tickEvents) {
                    if (now % Math.max(1, integer(event, "every", 20)) != 0) continue;
                    Ctx ctx = Ctx.of(player);
                    if (Actions.test(obj(event, "if"), ctx)) Actions.run(arr(event, "do"), ctx);
                }
            }
            if (itemTickers) {
                tickItem(player, player.getMainHandItem(), "held", now);
                for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                    tickItem(player, player.getItemBySlot(slot), "worn", now);
                }
            }
        }
    }
}
