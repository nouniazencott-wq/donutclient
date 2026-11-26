// What Shard AI knows about modding Minecraft 26.3 with Fabric.
//
// Minecraft's modding API changes a lot between versions, and most tutorials
// (and most of what a language model remembers) describe older ones. Every
// signature and JSON shape below was taken from the real 26.3 jars and then
// compiled and run on a test server, so the model can copy from it instead of
// guessing. When you bump core/versions.js, re-verify this file.
//
// Keep this text free of backticks so it stays a single raw template string.

import { JAVA_TARGET as TARGET } from './versions.js';

export const KNOWLEDGE = String.raw`# Modding reference: Minecraft ${TARGET.minecraft}, Fabric Loader ${TARGET.loader}, Fabric API ${TARGET.fabricApi}, Java ${TARGET.java}

Minecraft ${TARGET.minecraft} ships unobfuscated, so all names are Mojang's own (Level, ServerLevel, Component, ItemStack, BlockPos, Identifier). There are no Yarn names. This version differs from what older tutorials show; where your memory disagrees with this reference, this reference is right.

## Renamed or removed since older versions

- ResourceLocation -> net.minecraft.resources.Identifier. Identifier.fromNamespaceAndPath(ns, path), Identifier.withDefaultNamespace(path).
- Vanilla entity type constants live in net.minecraft.world.entity.EntityTypes (EntityTypes.ZOMBIE, EntityTypes.LIGHTNING_BOLT). EntityType is only the type class and EntityType.Builder.
- The game no longer uses GLFW. There is no org.lwjgl.glfw. Key codes are com.mojang.blaze3d.platform.InputConstants.KEY_R, KEY_SPACE, KEY_LSHIFT, KEY_F6 ...; key type is InputConstants.Type.KEYBOARD or .MOUSE.
- GuiGraphics -> net.minecraft.client.gui.GuiGraphicsExtractor. drawString -> text(...), drawCenteredString -> centeredText(...).
- Screens override extractRenderState(GuiGraphicsExtractor, int mouseX, int mouseY, float partialTick), not render. Open one with Minecraft.getInstance().gui.setScreen(screen); the current one is mc.gui.screen().
- mc.options.hideGui -> mc.gui.hud.isHidden().
- player.displayClientMessage(c, true) -> player.sendOverlayMessage(c) (action bar). Chat line: player.sendSystemMessage(c).
- entity.hurtMarked = true -> entity.syncVelocity = true (set it after changing a player's velocity on the server).
- source.hasPermission(2) -> .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).
- Item.use returns InteractionResult (SUCCESS, FAIL, PASS, CONSUME). There is no InteractionResultHolder.
- Fabric API renames: ItemGroupEvents -> CreativeModeTabEvents; FabricItemGroup -> FabricCreativeModeTab; KeyBindingHelper.registerKeyBinding -> KeyMappingHelper.registerKeyMapping; HudRenderCallback -> HudElementRegistry; ClientCommandManager -> ClientCommands; PayloadTypeRegistry.playC2S()/playS2C() -> serverboundPlay()/clientboundPlay().
- Data folders are singular: recipe, loot_table, advancement, tags/block, tags/item, tags/entity_type. Ore features live in worldgen/feature (not configured_feature). Loot tables use "condition" and "modifier" (see below), not "conditions" and "functions".

## Registering items and blocks

Every Item.Properties and BlockBehaviour.Properties needs setId(key) before the object is constructed, so register through helpers like these:

    static Item registerItem(String name, Function<Item.Properties, Item> factory, Item.Properties properties) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id(name));
        return Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties.setId(key)));
    }
    static Block registerBlock(String name, Function<BlockBehaviour.Properties, Block> factory, BlockBehaviour.Properties properties) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id(name));
        Block block = Registry.register(BuiltInRegistries.BLOCK, key, factory.apply(properties.setId(key)));
        registerItem(name, p -> new BlockItem(block, p), new Item.Properties().useBlockDescriptionPrefix());
        return block;
    }

Imports: net.minecraft.core.Registry, net.minecraft.core.registries.BuiltInRegistries, net.minecraft.core.registries.Registries, net.minecraft.resources.ResourceKey, net.minecraft.world.item.{Item, BlockItem, ItemStack, Items, Rarity}, net.minecraft.world.level.block.{Block, Blocks, SoundType}, net.minecraft.world.level.block.state.{BlockBehaviour, BlockState}, net.minecraft.world.level.material.MapColor.

Registration must happen during mod init (static fields of a class that onInitialize touches are fine). Registering later crashes: the registries freeze.

Item.Properties methods: stacksTo(n), durability(n), rarity(Rarity.RARE), fireResistant(), food(FoodProperties), food(FoodProperties, Consumable), sword(ToolMaterial, attackDamage, attackSpeed), pickaxe(...), axe(...), shovel(...), hoe(...), humanoidArmor(ArmorMaterial, ArmorType), enchantable(n), repairable(Item), craftRemainder(Item), useCooldown(seconds), spawnEgg(EntityType), component(DataComponents.X, value). Tools and armor are plain Item (Item::new) with these properties; there is no SwordItem/PickaxeItem/ArmorItem class.

    // tools: (incorrectBlocksForDrops, durability, speed, attackDamageBonus, enchantmentValue, repairItems)
    static final TagKey<Item> RUBY_REPAIR = TagKey.create(Registries.ITEM, id("ruby_repair"));   // needs data/<id>/tags/item/ruby_repair.json
    static final ToolMaterial RUBY = new ToolMaterial(BlockTags.INCORRECT_FOR_DIAMOND_TOOL, 1800, 8.5f, 3.5f, 14, RUBY_REPAIR);
    registerItem("ruby_sword", Item::new, new Item.Properties().sword(RUBY, 3.0f, -2.4f));
    registerItem("ruby_pickaxe", Item::new, new Item.Properties().pickaxe(RUBY, 1.0f, -2.8f));
    // vanilla materials: ToolMaterial.WOOD, STONE, COPPER, IRON, DIAMOND, GOLD, NETHERITE

    // armor: (durabilityMultiplier, defense per ArmorType, enchantmentValue, equipSound, toughness, knockbackResistance, repairItems, equipment asset)
    static final ArmorMaterial RUBY_ARMOR = new ArmorMaterial(30,
            Map.of(ArmorType.HELMET, 3, ArmorType.CHESTPLATE, 8, ArmorType.LEGGINGS, 6, ArmorType.BOOTS, 3, ArmorType.BODY, 11),
            12, SoundEvents.ARMOR_EQUIP_DIAMOND, 2.0f, 0.0f, RUBY_REPAIR, EquipmentAssets.DIAMOND);
    registerItem("ruby_helmet", Item::new, new Item.Properties().humanoidArmor(RUBY_ARMOR, ArmorType.HELMET));
    // net.minecraft.world.item.equipment.{ArmorMaterial, ArmorType, EquipmentAssets}. The worn look comes from the equipment
    // asset: reuse a vanilla one (LEATHER, COPPER, CHAINMAIL, IRON, GOLD, DIAMOND, NETHERITE). The inventory icon is your own texture.

    // food with an effect
    registerItem("spicy_taco", Item::new, new Item.Properties().food(
            new FoodProperties.Builder().nutrition(7).saturationModifier(0.8f).alwaysEdible().build(),
            Consumables.defaultFood().onConsume(new ApplyStatusEffectsConsumeEffect(
                    new MobEffectInstance(MobEffects.SPEED, 20 * 30, 1), 1.0f)).build()));
    // net.minecraft.world.food.FoodProperties, net.minecraft.world.item.component.Consumables,
    // net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect, net.minecraft.world.effect.{MobEffectInstance, MobEffects}
    // MobEffects: SPEED, SLOWNESS, HASTE, STRENGTH, INSTANT_HEALTH, JUMP_BOOST, REGENERATION, RESISTANCE, FIRE_RESISTANCE,
    // WATER_BREATHING, INVISIBILITY, NIGHT_VISION, POISON, WITHER, ABSORPTION, SLOW_FALLING, GLOWING, LEVITATION. Duration is in ticks (20 per second).

BlockBehaviour.Properties.of() methods: mapColor(MapColor.STONE), strength(hardness, blastResistance), requiresCorrectToolForDrops(), sound(SoundType.METAL), lightLevel(state -> 15), noOcclusion(), noCollision(), friction(f), speedFactor(f), jumpFactor(f), randomTicks(), instabreak(), noLootTable(). Copy a vanilla block with BlockBehaviour.Properties.ofFullCopy(Blocks.STONE). Ores: new DropExperienceBlock(UniformInt.of(3, 7), properties) (net.minecraft.util.valueproviders.UniformInt).

Creative tabs:

    CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT).register(output -> output.accept(RUBY_SWORD));
    // keys: BUILDING_BLOCKS, COLORED_BLOCKS, NATURAL_BLOCKS, FUNCTIONAL_BLOCKS, REDSTONE_BLOCKS, TOOLS_AND_UTILITIES, COMBAT, FOOD_AND_DRINKS, INGREDIENTS, SPAWN_EGGS
    // your own tab (lang key itemGroup.<id>.main):
    static final ResourceKey<CreativeModeTab> TAB_KEY = ResourceKey.create(Registries.CREATIVE_MODE_TAB, id("main"));
    static final CreativeModeTab TAB = Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, TAB_KEY, FabricCreativeModeTab.builder()
            .title(Component.translatable("itemGroup.my_mod.main")).icon(() -> new ItemStack(RUBY))
            .displayItems((params, output) -> { output.accept(RUBY); output.accept(RUBY_BLOCK); }).build());
    // net.fabricmc.fabric.api.creativetab.v1.{CreativeModeTabEvents, FabricCreativeModeTab}, net.minecraft.world.item.{CreativeModeTab, CreativeModeTabs}

## Custom item and block behaviour

Item overrides (class extends Item, constructor takes Properties):

    public InteractionResult use(Level level, Player player, InteractionHand hand)
    public InteractionResult useOn(UseOnContext context)                       // right-click on a block
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand)
    public void postHurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker)
    public boolean mineBlock(ItemStack stack, Level level, BlockState state, BlockPos pos, LivingEntity miner)
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity entity, EquipmentSlot slot)
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag)
    public boolean isFoil(ItemStack stack)                                      // enchanted glint

Block overrides (class extends Block, constructor takes Properties):

    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit)
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity)
    public void fallOn(Level level, BlockState state, BlockPos pos, Entity entity, double fallDistance)
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random)   // needs .randomTicks()
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity, InsideBlockEffectApplier applier, boolean intersects)
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player)
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack)

Run game logic on the server only: wrap it in "if (level instanceof ServerLevel serverLevel) { ... }" (or check !level.isClientSide()) and still return InteractionResult.SUCCESS on both sides so the hand swings.

## Things mods do (all server-side unless noted)

    // messages
    player.sendSystemMessage(Component.literal("chat"));                 player.sendOverlayMessage(Component.translatable("key"));
    serverPlayer.connection.send(new ClientboundSetTitleTextPacket(Component.literal("Title")));   // also ClientboundSetSubtitleTextPacket
    server.getPlayerList().broadcastSystemMessage(Component.literal("to everyone"), false);
    Component.literal("Shiny").withStyle(ChatFormatting.RED)                                       // net.minecraft.ChatFormatting

    // health, effects, damage, xp
    player.heal(4.0f); player.setHealth(player.getMaxHealth()); player.getFoodData().setFoodLevel(20);
    living.addEffect(new MobEffectInstance(MobEffects.STRENGTH, 200, 0));   living.hasEffect(MobEffects.POISON);   living.removeEffect(MobEffects.POISON);
    living.hurtServer(serverLevel, serverLevel.damageSources().magic(), 4.0f);    // also .playerAttack(player), .lightningBolt(), .onFire(), .generic()
    living.igniteForSeconds(4.0f); living.setGlowingTag(true); entity.setCustomName(Component.literal("Bob")); entity.discard();
    player.giveExperiencePoints(5); player.giveExperienceLevels(1);
    player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40.0);
    player.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(new AttributeModifier(id("speedy"), 0.2, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    player.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(id("speedy"));
    // Attributes: MAX_HEALTH, MOVEMENT_SPEED, ATTACK_DAMAGE, ATTACK_SPEED, ARMOR, JUMP_STRENGTH, GRAVITY, SCALE, STEP_HEIGHT, SAFE_FALL_DISTANCE, BLOCK_INTERACTION_RANGE, ENTITY_INTERACTION_RANGE, LUCK

    // movement
    player.teleportTo(x, y, z);
    player.setDeltaMovement(player.getLookAngle().scale(1.5)); player.syncVelocity = true;
    Vec3 eye = player.getEyePosition(); Vec3 look = player.getLookAngle(); BlockPos pos = player.blockPosition();
    BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(48.0)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
    if (hit.getType() != HitResult.Type.MISS) { BlockPos target = hit.getBlockPos(); Vec3 point = hit.getLocation(); }

    // items
    ItemStack stack = new ItemStack(Items.DIAMOND, 3);
    if (!player.addItem(stack)) player.spawnAtLocation(serverLevel, stack);          // drop it if the inventory is full
    ItemStack held = player.getMainHandItem(); held.is(MY_ITEM); held.is(ItemTags.SWORDS); held.shrink(1); held.isEmpty();
    stack.hurtAndBreak(1, player, hand);                                             // use up durability
    player.getCooldowns().addCooldown(stack, 40); player.getCooldowns().isOnCooldown(stack);
    stack.set(DataComponents.CUSTOM_NAME, Component.literal("Excalibur"));           // net.minecraft.core.component.DataComponents
    stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("A legendary blade"))));
    stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
    Holder<Enchantment> sharpness = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS);
    stack.enchant(sharpness, 5);
    level.addFreshEntity(new ItemEntity(level, x, y, z, stack));                     // net.minecraft.world.entity.item.ItemEntity

    // blocks and world
    level.getBlockState(pos).is(Blocks.BEDROCK); state.is(BlockTags.LOGS);
    level.setBlockAndUpdate(pos, Blocks.GOLD_BLOCK.defaultBlockState()); level.destroyBlock(pos, true);
    level.explode(null, x, y, z, 3.0f, Level.ExplosionInteraction.TNT);              // NONE = no block damage, also BLOCK, MOB
    level.playSound(null, pos, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 1.0f, 1.0f);
    // some SoundEvents fields are Holder<SoundEvent>; add .value() if the compiler says so, e.g. SoundEvents.TRIDENT_THUNDER.value()
    serverLevel.sendParticles(ParticleTypes.FLAME, x, y, z, 20, 0.3, 0.3, 0.3, 0.02);   // (type, pos, count, spread xyz, speed)
    int roll = level.getRandom().nextInt(10); float chance = level.getRandom().nextFloat();
    for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(8.0), e -> e != player)) { }

    // spawning
    Zombie zombie = EntityTypes.ZOMBIE.spawn(serverLevel, pos, EntitySpawnReason.TRIGGERED);
    LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(serverLevel, EntitySpawnReason.TRIGGERED);
    if (bolt != null) { bolt.snapTo(hit.getLocation()); serverLevel.addFreshEntity(bolt); }
    LargeFireball fireball = new LargeFireball(serverLevel, player, look, 2);        // last arg: explosion power
    fireball.setPos(eye.add(look)); serverLevel.addFreshEntity(fireball);
    Projectile.spawnProjectileFromRotation(Snowball::new, serverLevel, new ItemStack(Items.SNOWBALL), player, 0.0f, 1.5f, 1.0f);
    Projectile.spawnProjectileFromRotation((lvl, shooter, ammo) -> new Arrow(lvl, shooter, ammo, null), serverLevel, new ItemStack(Items.ARROW), player, 0.0f, 3.0f, 1.0f);
    PrimedTnt tnt = new PrimedTnt(serverLevel, x, y, z, player); tnt.setFuse(40); serverLevel.addFreshEntity(tnt);
    // packages: net.minecraft.world.entity.monster.zombie.Zombie, net.minecraft.world.entity.LightningBolt,
    // net.minecraft.world.entity.projectile.Projectile, ...projectile.hurtingprojectile.{LargeFireball, SmallFireball},
    // ...projectile.arrow.Arrow, ...projectile.throwableitemprojectile.Snowball, net.minecraft.world.entity.item.PrimedTnt

    // data that is saved with the player (survives relog)
    static final AttachmentType<Integer> COINS = AttachmentRegistry.createPersistent(id("coins"), Codec.INT);   // net.fabricmc.fabric.api.attachment.v1
    int coins = player.getAttachedOrElse(COINS, 0); player.setAttached(COINS, coins + 1);
    // a game rule: static final GameRule<Boolean> RULE = GameRuleBuilder.forBoolean(false).buildAndRegister(id("double_drops"));
    //              boolean on = serverLevel.getGameRules().get(RULE);     // net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder, net.minecraft.world.level.gamerules.GameRule

There is no scheduler. For "after N seconds" keep a tick counter and use ServerTickEvents.

## Events (Fabric API)

    PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> { });            // BEFORE returns boolean (false cancels)
    UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> InteractionResult.PASS);        // PASS lets vanilla continue
    UseItemCallback.EVENT.register((player, level, hand) -> InteractionResult.PASS);
    AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> InteractionResult.PASS);
    AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> InteractionResult.PASS);
    UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> InteractionResult.PASS);
    ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> { });                       // damageSource.getEntity() is the killer or null
    ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> true);                   // false cancels the damage
    ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> { });
    ServerPlayerEvents.JOIN.register(player -> { });   ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> { });
    ServerTickEvents.END_SERVER_TICK.register(server -> { });   ServerTickEvents.END_LEVEL_TICK.register(serverLevel -> { });
    ServerLifecycleEvents.SERVER_STARTED.register(server -> { });
    ServerEntityEvents.ENTITY_LOAD.register((entity, serverLevel) -> { });
    // packages: net.fabricmc.fabric.api.event.player.*, net.fabricmc.fabric.api.entity.event.v1.{ServerLivingEntityEvents, ServerPlayerEvents},
    // net.fabricmc.fabric.api.event.lifecycle.v1.{ServerTickEvents, ServerLifecycleEvents, ServerEntityEvents}
    // The player callbacks fire on both sides; guard with !level.isClientSide(). Loop players with server.getPlayerList().getPlayers(); server.getTickCount().

## Commands

    CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> {
        dispatcher.register(Commands.literal("heal").executes(context -> {
            ServerPlayer player = context.getSource().getPlayerOrException();
            player.setHealth(player.getMaxHealth());
            context.getSource().sendSuccess(() -> Component.literal("Healed!"), false);
            return 1;
        }));
        dispatcher.register(Commands.literal("rubies")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))             // operators only
                .then(Commands.argument("target", EntityArgument.player())
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 64)).executes(context -> {
                            ServerPlayer target = EntityArgument.getPlayer(context, "target");
                            int count = IntegerArgumentType.getInteger(context, "count");
                            return count;
                        }))));
    });
    // net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback, net.minecraft.commands.Commands,
    // net.minecraft.commands.arguments.EntityArgument, com.mojang.brigadier.arguments.{IntegerArgumentType, StringArgumentType, BoolArgumentType}
    // context.getSource(): getPlayerOrException(), getLevel(), getPosition(), getServer(), sendSuccess(() -> component, broadcastToOps), sendFailure(component)

## Status effects, mobs, ore generation, enchantments

    // custom effect (lang: effect.<id>.sizzle). Use the Holder in MobEffectInstance.
    static final Holder<MobEffect> SIZZLE = Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT, id("sizzle"), new SizzleEffect());
    class SizzleEffect extends MobEffect {
        SizzleEffect() { super(MobEffectCategory.HARMFUL, 0xFF6A00); }
        @Override public boolean applyEffectTick(ServerLevel level, LivingEntity entity, int amplifier) { entity.igniteForSeconds(2.0f); return true; }
        @Override public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) { return duration % 20 == 0; }
    }

    // custom mob that reuses a vanilla model (lang: entity.<id>.guard)
    static final ResourceKey<EntityType<?>> GUARD_KEY = ResourceKey.create(Registries.ENTITY_TYPE, id("guard"));
    static final EntityType<Guard> GUARD = Registry.register(BuiltInRegistries.ENTITY_TYPE, GUARD_KEY,
            EntityType.Builder.<Guard>of(Guard::new, MobCategory.MONSTER).sized(0.6f, 1.95f).clientTrackingRange(8).build(GUARD_KEY));
    // in onInitialize:
    FabricDefaultAttributeRegistry.register(GUARD, Zombie.createAttributes().add(Attributes.MAX_HEALTH, 60.0).add(Attributes.ATTACK_DAMAGE, 8.0));
    public static class Guard extends Zombie {
        public Guard(EntityType<? extends Guard> type, Level level) { super(type, level); }
        @Override protected boolean isSunSensitive() { return false; }
    }
    // spawn egg: registerItem("guard_spawn_egg", SpawnEggItem::new, new Item.Properties().spawnEgg(GUARD));
    // natural spawning: BiomeModifications.addSpawn(BiomeSelectors.foundInOverworld(), MobCategory.MONSTER, GUARD, 20, 1, 2);
    // client (required, or the game crashes when the mob is seen): EntityRendererRegistry.register(MyMod.GUARD, ZombieRenderer::new);
    //   net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry, net.minecraft.client.renderer.entity.ZombieRenderer
    // net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry, net.minecraft.world.entity.{EntityType, MobCategory}
    // Stick to subclassing a vanilla mob and reusing its renderer; brand-new models and animations are out of reach.

    // ore generation: two JSON files (below) plus
    static final ResourceKey<PlacedFeature> ORE_RUBY = ResourceKey.create(Registries.PLACED_FEATURE, id("ore_ruby"));
    BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.UNDERGROUND_ORES, ORE_RUBY);
    // net.fabricmc.fabric.api.biome.v1.{BiomeModifications, BiomeSelectors} (foundInOverworld, foundInTheNether, foundInTheEnd),
    // net.minecraft.world.level.levelgen.GenerationStep, net.minecraft.world.level.levelgen.placement.PlacedFeature

Enchantments are pure data: data/<id>/enchantment/<name>.json, plus a tag entry so the enchanting table offers it.

    data/<id>/enchantment/ruby_edge.json (lang: enchantment.<id>.ruby_edge)
    { "description": { "translate": "enchantment.my_mod.ruby_edge" }, "supported_items": "#minecraft:enchantable/sharp_weapon",
      "weight": 5, "max_level": 3, "min_cost": { "base": 5, "per_level_above_first": 8 }, "max_cost": { "base": 25, "per_level_above_first": 8 },
      "anvil_cost": 2, "slots": ["mainhand"],
      "effects": { "minecraft:damage": [ { "effect": { "type": "minecraft:add", "value": { "type": "minecraft:linear", "base": 2.0, "per_level_above_first": 1.0 } } } ] } }
    data/minecraft/tags/enchantment/in_enchanting_table.json   { "values": ["my_mod:ruby_edge"] }
    // item tags for supported_items: enchantable/sharp_weapon, melee_weapon, weapon, mining, mining_loot, armor, head_armor, chest_armor, leg_armor, foot_armor, bow, crossbow, trident, durability

## Client code (src/client/java only)

    public class MyModClient implements ClientModInitializer {
        private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(MyMod.id("main"));   // lang: key.category.<id>.main
        private static KeyMapping dashKey;

        @Override public void onInitializeClient() {
            dashKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.my_mod.dash", InputConstants.Type.KEYBOARD, InputConstants.KEY_R, CATEGORY));
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                while (dashKey.consumeClick()) {                                  // dashKey.isDown() for hold-style keys
                    if (client.player != null) ClientPlayNetworking.send(new MyMod.DashPayload(1.5f));
                }
            });

            HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, MyMod.id("hud"), (graphics, delta) -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player == null || mc.gui.hud.isHidden()) return;
                String text = "XYZ " + mc.player.blockPosition().toShortString();
                graphics.fill(4, 4, 10 + mc.font.width(text), 8 + mc.font.lineHeight, 0x80000000);     // x1, y1, x2, y2, ARGB
                graphics.text(mc.font, text, 7, 7, 0xFFFFFFFF);                                        // String or Component
                graphics.centeredText(mc.font, Component.literal("hi"), graphics.guiWidth() / 2, 12, 0xFFFFD75E);
                graphics.item(new ItemStack(Items.CLOCK), 4, graphics.guiHeight() - 20);
            });
        }
    }

Colours are ARGB: always include alpha (0xFFFFFFFF is white; 0x00FFFFFF is invisible). Useful client state: mc.player, mc.level, mc.font, mc.getFps(), mc.hitResult (instanceof EntityHitResult / BlockHitResult), mc.options.keyJump.isDown(), mc.gui.screen() == null (no menu open), mc.player.playSound(SoundEvents.X, 1.0f, 1.0f). Other HUD anchors: HudElementRegistry.addLast(id, element), VanillaHudElements.HOTBAR, CROSSHAIR, HEALTH_BAR.
Imports: net.fabricmc.api.ClientModInitializer, net.minecraft.client.{Minecraft, KeyMapping}, com.mojang.blaze3d.platform.InputConstants, net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper, net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents, net.fabricmc.fabric.api.client.rendering.v1.hud.{HudElementRegistry, VanillaHudElements}.

A key press only exists on the client. To make it change the world (dash, shoot, heal), send a packet to the server:

    // in src/main (shared)
    public record DashPayload(float power) implements CustomPacketPayload {
        public static final Type<DashPayload> TYPE = new Type<>(MyMod.id("dash"));
        public static final StreamCodec<RegistryFriendlyByteBuf, DashPayload> CODEC = StreamCodec.composite(ByteBufCodecs.FLOAT, DashPayload::power, DashPayload::new);
        @Override public Type<DashPayload> type() { return TYPE; }
    }
    // in onInitialize:
    PayloadTypeRegistry.serverboundPlay().register(DashPayload.TYPE, DashPayload.CODEC);
    ServerPlayNetworking.registerGlobalReceiver(DashPayload.TYPE, (payload, context) -> {
        ServerPlayer player = context.player();       // already on the server thread
        player.setDeltaMovement(player.getLookAngle().scale(Math.min(payload.power(), 2.0f))); player.syncVelocity = true;
    });
    // payload with no fields: StreamCodec.unit(new PingPayload()). Other codecs: ByteBufCodecs.INT, BOOL, STRING_UTF8, DOUBLE.
    // server -> client: PayloadTypeRegistry.clientboundPlay().register(...); ServerPlayNetworking.send(serverPlayer, payload);
    //                   client: ClientPlayNetworking.registerGlobalReceiver(TYPE, (payload, context) -> { context.client(); });
    // net.fabricmc.fabric.api.networking.v1.{PayloadTypeRegistry, ServerPlayNetworking}, net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking,
    // net.minecraft.network.protocol.common.custom.CustomPacketPayload, net.minecraft.network.codec.{StreamCodec, ByteBufCodecs}, net.minecraft.network.RegistryFriendlyByteBuf
    // Never trust numbers from the client: clamp them on the server.

Other client pieces:

    ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
            ClientCommands.literal("togglehud").executes(context -> { context.getSource().sendFeedback(Component.literal("ok")); return 1; })));
    ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> { if (stack.is(MyMod.RUBY)) lines.add(Component.literal("Shiny")); });

    public class MyScreen extends Screen {                                   // net.minecraft.client.gui.screens.Screen
        public MyScreen() { super(Component.translatable("screen.my_mod.title")); }
        @Override protected void init() {
            addRenderableWidget(Button.builder(Component.literal("Click"), button -> onClose()).bounds(width / 2 - 60, height / 2, 120, 20).build());
        }
        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            super.extractRenderState(graphics, mouseX, mouseY, partialTick);
            graphics.centeredText(font, title, width / 2, height / 2 - 30, 0xFFFFFFFF);
        }
        @Override public boolean isPauseScreen() { return false; }
    }

## Mixins

Use a mixin only when no event or override can do the job. Put it in the package <base>.mixin (client-only ones in src/client/java, same package); it is registered automatically.

    @Mixin(LivingEntity.class)
    public abstract class JumpBoostMixin {
        @Inject(method = "jumpFromGround", at = @At("TAIL"))
        private void mymod$boost(CallbackInfo ci) {
            if ((Object) this instanceof Player player && player.getMainHandItem().is(MyMod.RUBY)) {
                player.setDeltaMovement(player.getDeltaMovement().add(0.0, 0.2, 0.0));
            }
        }
    }
    // org.spongepowered.asm.mixin.{Mixin, injection.At, injection.Inject, injection.callback.CallbackInfo}
    // A wrong method name crashes the game at startup, so only target methods you are sure exist in ${TARGET.minecraft}.

## Resource files (under src/main/resources)

assets/<id>/lang/en_us.json: one entry per visible name: item.<id>.<name>, block.<id>.<name>, itemGroup.<id>.<name>, effect.<id>.<name>, entity.<id>.<name>, enchantment.<id>.<name>, key.<id>.<name>, key.category.<id>.<name>, plus any Component.translatable keys you use.

Every item (and every block's item form) needs an item definition, a model and a texture:

    assets/<id>/items/ruby.json            { "model": { "type": "minecraft:model", "model": "<id>:item/ruby" } }
    assets/<id>/models/item/ruby.json      { "parent": "minecraft:item/generated", "textures": { "layer0": "<id>:item/ruby" } }
                                           tools, weapons, wands: "parent": "minecraft:item/handheld"
    assets/<id>/textures/item/ruby.png     (a @@@ TEXTURE section)

Every block needs:

    assets/<id>/blockstates/ruby_block.json    { "variants": { "": { "model": "<id>:block/ruby_block" } } }
    assets/<id>/models/block/ruby_block.json   { "parent": "minecraft:block/cube_all", "textures": { "all": "<id>:block/ruby_block" } }
                                               different top/side: "minecraft:block/cube_column" with "end" and "side";
                                               all six: "minecraft:block/cube" with "up","down","north","south","east","west","particle"
    assets/<id>/items/ruby_block.json          { "model": { "type": "minecraft:model", "model": "<id>:block/ruby_block" } }
    assets/<id>/textures/block/ruby_block.png  (a @@@ TEXTURE section)
    data/<id>/loot_table/blocks/ruby_block.json, and usually tags so the right tool mines it

Spawn eggs use a normal generated item model with their own texture.

Recipes: data/<id>/recipe/<name>.json

    { "type": "minecraft:crafting_shaped", "category": "equipment", "key": { "#": "minecraft:stick", "X": "<id>:ruby" },
      "pattern": ["X", "X", "#"], "result": { "id": "<id>:ruby_sword" } }
    { "type": "minecraft:crafting_shapeless", "category": "misc", "ingredients": ["<id>:ruby_block"], "result": { "id": "<id>:ruby", "count": 9 } }
    { "type": "minecraft:smelting", "category": "misc", "ingredient": "<id>:ruby_ore", "result": { "id": "<id>:ruby" }, "experience": 1.0, "cookingtime": 200 }
    also "minecraft:blasting" (cookingtime 100), "minecraft:smoking", "minecraft:campfire_cooking" (cookingtime 600) with the same shape.
    An ingredient is a plain string: an item id, or a tag with # in front ("#minecraft:planks"). Categories: building, redstone, equipment, misc (cooking: food, blocks, misc).

Loot tables: data/<id>/loot_table/blocks/<name>.json (mobs: loot_table/entities/<name>.json with "type": "minecraft:entity")

    drops itself:
    { "type": "minecraft:block", "pools": [ { "rolls": 1, "condition": { "type": "minecraft:survives_explosion" },
      "entries": [ { "type": "minecraft:item", "name": "<id>:ruby_block" } ] } ] }

    ore (silk touch gives the block, otherwise the gem, fortune applies):
    { "type": "minecraft:block", "pools": [ { "rolls": 1, "entries": [ { "type": "minecraft:alternatives", "children": [
      { "type": "minecraft:item", "condition": "minecraft:tool/can_silk_touch", "name": "<id>:ruby_ore" },
      { "type": "minecraft:item", "name": "<id>:ruby", "modifier": [
        { "type": "minecraft:set_count", "count": { "type": "minecraft:uniform", "min": 1, "max": 2 } },
        { "type": "minecraft:apply_bonus", "enchantment": "minecraft:fortune", "formula": "minecraft:ore_drops" },
        { "type": "minecraft:explosion_decay" } ] } ] } ] } ] }

Tags: data/<namespace>/tags/<type>/<name>.json with { "values": ["<id>:thing"] }. Adding to a vanilla tag merges with it.

    data/minecraft/tags/block/mineable/pickaxe.json (also axe, shovel, hoe)    which tool mines the block fast
    data/minecraft/tags/block/needs_stone_tool.json | needs_iron_tool.json | needs_diamond_tool.json    minimum tier
    data/minecraft/tags/item/swords.json, pickaxes.json, axes.json, shovels.json, hoes.json, head_armor.json, chest_armor.json, leg_armor.json, foot_armor.json
        (add your tools and armor so enchanting works)
    data/<id>/tags/item/<name>.json for your own tags (tool repair materials)

Ore generation: data/<id>/worldgen/feature/ore_ruby.json and data/<id>/worldgen/placed_feature/ore_ruby.json

    { "type": "minecraft:ore", "size": 6, "discard_chance_on_air_exposure": 0.0, "targets": [
      { "state": "<id>:ruby_ore", "target": { "predicate_type": "minecraft:tag_match", "tag": "minecraft:stone_ore_replaceables" } },
      { "state": "<id>:ruby_ore", "target": { "predicate_type": "minecraft:tag_match", "tag": "minecraft:deepslate_ore_replaceables" } } ] }
    { "feature": "<id>:ore_ruby", "placement": [ { "type": "minecraft:count", "count": 6 }, { "type": "minecraft:in_square" },
      { "type": "minecraft:height_range", "height": { "type": "minecraft:uniform", "min_inclusive": { "absolute": -48 }, "max_inclusive": { "absolute": 32 } } },
      { "type": "minecraft:biome" } ] }
    "state" is a plain block id string. Nether ores target "minecraft:base_stone_nether". Diamond-rare is count 4-7, iron-common is 10-20.`;
