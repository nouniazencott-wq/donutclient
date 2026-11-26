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
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Runs the action lists a mod description is made of ("on_use", "do", "then" ...).
 *
 * Everything here happens on the server side of the game, one action at a
 * time. A broken action is logged and skipped; it never takes the game down.
 */
final class Actions {
    private static final int MAX_DEPTH = 10;
    private static final Map<String, Integer> COLORS = Map.ofEntries(
            Map.entry("black", 0x000000), Map.entry("dark_blue", 0x0000AA), Map.entry("dark_green", 0x00AA00), Map.entry("dark_aqua", 0x00AAAA),
            Map.entry("dark_red", 0xAA0000), Map.entry("dark_purple", 0xAA00AA), Map.entry("gold", 0xFFAA00), Map.entry("gray", 0xAAAAAA),
            Map.entry("dark_gray", 0x555555), Map.entry("blue", 0x5555FF), Map.entry("green", 0x55FF55), Map.entry("aqua", 0x55FFFF),
            Map.entry("red", 0xFF5555), Map.entry("light_purple", 0xFF55FF), Map.entry("purple", 0xFF55FF), Map.entry("yellow", 0xFFFF55), Map.entry("white", 0xFFFFFF));

    private record Delayed(long due, JsonArray list, Ctx ctx) {}

    private static final List<Delayed> QUEUE = new ArrayList<>();
    private static final Map<UUID, Map<Identifier, Long>> MODIFIER_EXPIRY = new HashMap<>();

    /** Run a list of actions. False means a "stop" action ended it early. */
    static boolean run(JsonArray list, Ctx ctx) {
        if (list == null || ctx == null || ctx.level == null || !Lock.open(ctx.level)) return false;
        if (ctx.depth >= MAX_DEPTH) return true;
        ctx.depth++;
        try {
            for (JsonElement element : list) {
                if (ctx.stopped) break;
                if (!element.isJsonObject()) continue;
                JsonObject action = element.getAsJsonObject();
                try {
                    one(action, ctx);
                } catch (RuntimeException error) {
                    ShardEngine.problem("action \"" + str(action, "action", "?") + "\"", error);
                }
            }
        } finally {
            ctx.depth--;
        }
        return !ctx.stopped;
    }

    /** Called once per server tick: delayed actions and temporary attribute boosts. */
    static void tick(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        if (!QUEUE.isEmpty()) {
            List<Delayed> due = new ArrayList<>();
            for (Iterator<Delayed> it = QUEUE.iterator(); it.hasNext(); ) {
                Delayed delayed = it.next();
                if (delayed.due() <= now) {
                    due.add(delayed);
                    it.remove();
                }
            }
            for (Delayed delayed : due) {
                if (delayed.ctx().self == null || delayed.ctx().self.isAlive()) run(delayed.list(), delayed.ctx());
            }
        }
        if (!MODIFIER_EXPIRY.isEmpty() && now % 5 == 0) {
            for (Iterator<Map.Entry<UUID, Map<Identifier, Long>>> players = MODIFIER_EXPIRY.entrySet().iterator(); players.hasNext(); ) {
                Map.Entry<UUID, Map<Identifier, Long>> entry = players.next();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                for (Iterator<Map.Entry<Identifier, Long>> mods = entry.getValue().entrySet().iterator(); mods.hasNext(); ) {
                    Map.Entry<Identifier, Long> mod = mods.next();
                    if (mod.getValue() > now && player != null) continue;
                    if (player != null) {
                        for (AttributeInstance instance : player.getAttributes().getSyncableAttributes()) instance.removeModifier(mod.getKey());
                    }
                    mods.remove();
                }
                if (entry.getValue().isEmpty()) players.remove();
            }
        }
    }

    static void forget() {
        QUEUE.clear();
        MODIFIER_EXPIRY.clear();
    }

    // ---- who and where ---------------------------------------------------------------

    private static LivingEntity who(JsonObject action, Ctx ctx) {
        return switch (str(action, "who", "self")) {
            case "target" -> ctx.target instanceof LivingEntity living ? living : null;
            case "player" -> ctx.player;
            default -> ctx.self;
        };
    }

    static BlockHitResult ray(Ctx ctx, double range) {
        LivingEntity viewer = ctx.player != null ? ctx.player : ctx.self;
        if (viewer == null) return null;
        Vec3 eye = viewer.getEyePosition();
        Vec3 end = eye.add(viewer.getLookAngle().scale(Math.min(Math.max(range, 1), 128)));
        BlockHitResult hit = ctx.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, viewer));
        return hit.getType() == HitResult.Type.MISS ? null : hit;
    }

    /** Where an action happens. Null when "look" finds nothing in range. */
    private static Vec3 at(JsonObject action, Ctx ctx) {
        Vec3 base;
        switch (str(action, "at", "self")) {
            case "target" -> base = ctx.target != null ? ctx.target.position() : null;
            case "block" -> base = ctx.block != null ? Vec3.atCenterOf(ctx.block) : null;
            case "point" -> base = ctx.point;
            case "look" -> {
                BlockHitResult hit = ray(ctx, num(action, "range", 32));
                base = hit == null ? null : hit.getLocation();
                if (hit != null) ctx.block = hit.getBlockPos();
            }
            case "look_side" -> {
                BlockHitResult hit = ray(ctx, num(action, "range", 32));
                base = hit == null ? null : Vec3.atCenterOf(hit.getBlockPos().relative(hit.getDirection()));
            }
            default -> base = ctx.self != null ? ctx.self.position() : ctx.point;
        }
        if (base == null) return null;
        return base.add(0, num(action, "up", 0), 0);
    }

    // ---- text ------------------------------------------------------------------------

    static String fill(String template, Ctx ctx) {
        if (template.indexOf('{') < 0) return template;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf('{', i);
            int close = open < 0 ? -1 : template.indexOf('}', open);
            if (open < 0 || close < 0) {
                out.append(template, i, template.length());
                break;
            }
            out.append(template, i, open);
            String key = template.substring(open + 1, close);
            String value = placeholder(key, ctx);
            out.append(value != null ? value : template.substring(open, close + 1));
            i = close + 1;
        }
        return out.toString();
    }

    private static String whole(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static String placeholder(String key, Ctx ctx) {
        LivingEntity self = ctx.self;
        if (key.startsWith("var:")) return ctx.player == null ? "0" : whole(ShardEngine.getVar(ctx.player, key.substring(4)));
        return switch (key) {
            case "player" -> ctx.player != null ? ctx.player.getName().getString() : (self != null ? self.getName().getString() : "");
            case "target" -> ctx.target != null ? ctx.target.getName().getString() : "";
            case "x" -> self != null ? Integer.toString(self.blockPosition().getX()) : "";
            case "y" -> self != null ? Integer.toString(self.blockPosition().getY()) : "";
            case "z" -> self != null ? Integer.toString(self.blockPosition().getZ()) : "";
            case "health" -> self != null ? whole(Math.ceil(self.getHealth())) : "";
            case "max_health" -> self != null ? whole(self.getMaxHealth()) : "";
            case "px" -> ctx.point != null ? Integer.toString((int) Math.floor(ctx.point.x)) : "";
            case "py" -> ctx.point != null ? Integer.toString((int) Math.floor(ctx.point.y)) : "";
            case "pz" -> ctx.point != null ? Integer.toString((int) Math.floor(ctx.point.z)) : "";
            case "distance" -> ctx.point != null && self != null ? Integer.toString((int) Math.round(Math.sqrt(self.distanceToSqr(ctx.point)))) : "";
            default -> null;
        };
    }

    static MutableComponent text(String template, Ctx ctx, String color) {
        MutableComponent component = Component.literal(fill(template, ctx));
        Integer rgb = color(color);
        return rgb == null ? component : component.withColor(rgb);
    }

    static Integer color(String name) {
        if (name == null || name.isEmpty()) return null;
        if (name.startsWith("#") && name.length() == 7) {
            try {
                return Integer.parseInt(name.substring(1), 16);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return COLORS.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    // ---- looking things up -----------------------------------------------------------

    static Item item(String name) {
        return BuiltInRegistries.ITEM.getOptional(Json.ref(name, ShardEngine.OWN_ITEMS)).orElse(Items.AIR);
    }

    static Block block(String name) {
        return BuiltInRegistries.BLOCK.getOptional(Json.ref(name, ShardEngine.OWN_BLOCKS)).orElse(null);
    }

    static EntityType<?> entity(String name) {
        return BuiltInRegistries.ENTITY_TYPE.getOptional(Json.ref(name, ShardEngine.OWN_MOBS)).orElse(null);
    }

    static Optional<Holder.Reference<MobEffect>> effect(String name) {
        return BuiltInRegistries.MOB_EFFECT.get(Json.ref(name, ShardEngine.OWN_EFFECTS));
    }

    /** "minecraft:stone", "storm_ore" or a tag like "#minecraft:logs". */
    static boolean blockMatches(BlockState state, String spec) {
        if (spec == null || spec.isEmpty()) return true;
        if (spec.startsWith("#")) return state.is(TagKey.create(Registries.BLOCK, Json.ref(spec, Set.of())));
        Block block = block(spec);
        return block != null && state.is(block);
    }

    static boolean blockMatchesAny(BlockState state, JsonArray specs) {
        if (specs.isEmpty()) return true;
        for (JsonElement spec : specs) if (blockMatches(state, spec.getAsString())) return true;
        return false;
    }

    static boolean entityMatches(Entity entity, String spec) {
        if (spec == null || spec.isEmpty()) return entity != null;
        if (entity == null) return false;
        return switch (spec) {
            case "monster", "monsters" -> entity instanceof Monster;
            case "animal", "animals" -> entity instanceof Animal;
            case "player", "players" -> entity instanceof Player;
            case "mob", "mobs" -> entity instanceof LivingEntity && !(entity instanceof Player);
            case "living", "all" -> entity instanceof LivingEntity;
            default -> entity.getType() == entity(spec);
        };
    }

    private static DamageSource damageSource(String type, Ctx ctx) {
        return switch (type) {
            case "fire" -> ctx.level.damageSources().onFire();
            case "lightning" -> ctx.level.damageSources().lightningBolt();
            case "generic" -> ctx.level.damageSources().generic();
            case "player" -> ctx.player != null ? ctx.level.damageSources().playerAttack(ctx.player) : ctx.level.damageSources().generic();
            default -> ctx.level.damageSources().magic();
        };
    }

    // ---- conditions ------------------------------------------------------------------

    static boolean test(JsonObject condition, Ctx ctx) {
        if (condition == null) return true;
        for (Map.Entry<String, JsonElement> entry : condition.entrySet()) {
            if (!check(entry.getKey(), entry.getValue(), condition, ctx)) return false;
        }
        return true;
    }

    private static boolean wearing(LivingEntity entity, String name) {
        Item item = item(name);
        for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            if (entity.getItemBySlot(slot).is(item)) return true;
        }
        return false;
    }

    private static int count(ServerPlayer player, Item item) {
        int total = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static boolean check(String key, JsonElement value, JsonObject whole, Ctx ctx) {
        LivingEntity self = ctx.self;
        boolean flag = !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean() || value.getAsBoolean();
        switch (key) {
            case "not":
                return !value.isJsonObject() || !test(value.getAsJsonObject(), ctx);
            case "any":
                if (!value.isJsonArray()) return true;
                for (JsonElement option : value.getAsJsonArray()) if (option.isJsonObject() && test(option.getAsJsonObject(), ctx)) return true;
                return false;
            case "chance":
                return ctx.level.getRandom().nextDouble() < value.getAsDouble();
            case "day":
                return ctx.level.isBrightOutside() == flag;
            case "raining":
                return ctx.level.isRaining() == flag;
            case "dimension": {
                ResourceKey<Level> dimension = ctx.level.dimension();
                return switch (value.getAsString()) {
                    case "nether" -> dimension == Level.NETHER;
                    case "end" -> dimension == Level.END;
                    default -> dimension == Level.OVERWORLD;
                };
            }
            case "target_is":
                return entityMatches(ctx.target, value.getAsString());
            case "block_is":
                return ctx.block != null && blockMatches(ctx.level.getBlockState(ctx.block), value.getAsString());
            default:
                break;
        }
        if (self == null) return false;
        switch (key) {
            case "holding":
                return self.getMainHandItem().is(item(value.getAsString())) || self.getOffhandItem().is(item(value.getAsString()));
            case "wearing":
                for (JsonElement piece : value.isJsonArray() ? value.getAsJsonArray() : arr(whole, "wearing")) {
                    if (!wearing(self, piece.getAsString())) return false;
                }
                return true;
            case "sneaking":
                return self.isShiftKeyDown() == flag;
            case "sprinting":
                return self.isSprinting() == flag;
            case "on_ground":
                return self.onGround() == flag;
            case "in_water":
                return self.isInWater() == flag;
            case "on_fire":
                return self.isOnFire() == flag;
            case "health_below":
                return self.getHealth() < value.getAsDouble();
            case "health_above":
                return self.getHealth() > value.getAsDouble();
            case "below_y":
                return self.getY() < value.getAsDouble();
            case "above_y":
                return self.getY() > value.getAsDouble();
            case "has_effect":
                return effect(value.getAsString()).map(self::hasEffect).orElse(false);
            case "has_item": {
                if (ctx.player == null) return false;
                JsonObject spec = value.isJsonObject() ? value.getAsJsonObject() : null;
                String name = spec != null ? str(spec, "item", "") : value.getAsString();
                return count(ctx.player, item(name)) >= (spec != null ? integer(spec, "count", 1) : 1);
            }
            case "var": {
                if (ctx.player == null || !value.isJsonObject()) return false;
                JsonObject spec = value.getAsJsonObject();
                double current = ShardEngine.getVar(ctx.player, str(spec, "name", ""));
                if (has(spec, "equals") && current != num(spec, "equals", 0)) return false;
                if (has(spec, "min") && current < num(spec, "min", 0)) return false;
                return !has(spec, "max") || current <= num(spec, "max", 0);
            }
            default:
                return true;
        }
    }

    // ---- the actions -----------------------------------------------------------------

    private static void one(JsonObject a, Ctx ctx) {
        ServerLevel level = ctx.level;
        ServerPlayer player = ctx.player;
        switch (str(a, "action", "")) {
            case "message" -> {
                MutableComponent message = text(str(a, "text", ""), ctx, str(a, "color", null));
                Collection<ServerPlayer> receivers = switch (str(a, "to", "self")) {
                    case "all" -> level.getServer().getPlayerList().getPlayers();
                    case "target" -> ctx.target instanceof ServerPlayer other ? List.of(other) : List.<ServerPlayer>of();
                    default -> player != null ? List.of(player) : List.<ServerPlayer>of();
                };
                for (ServerPlayer receiver : receivers) {
                    switch (str(a, "style", "chat")) {
                        case "actionbar" -> receiver.sendOverlayMessage(message);
                        case "title" -> receiver.connection.send(new ClientboundSetTitleTextPacket(message));
                        case "subtitle" -> {
                            receiver.connection.send(new ClientboundSetSubtitleTextPacket(message));
                            receiver.connection.send(new ClientboundSetTitleTextPacket(Component.literal(" ")));
                        }
                        default -> receiver.sendSystemMessage(message);
                    }
                }
            }
            case "effect" -> {
                LivingEntity entity = who(a, ctx);
                Optional<Holder.Reference<MobEffect>> effect = effect(str(a, "effect", ""));
                if (entity == null || effect.isEmpty()) return;
                int ticks = "infinite".equals(str(a, "seconds", "")) ? MobEffectInstance.INFINITE_DURATION : (int) Math.round(num(a, "seconds", 10) * 20);
                int amplifier = Math.max(1, Math.min(integer(a, "level", 1), 255)) - 1;
                entity.addEffect(new MobEffectInstance(effect.get(), ticks, amplifier, false, !bool(a, "hide_particles", false)));
            }
            case "clear_effect" -> {
                LivingEntity entity = who(a, ctx);
                if (entity == null) return;
                if ("all".equals(str(a, "effect", "all"))) entity.removeAllEffects();
                else effect(str(a, "effect", "")).ifPresent(entity::removeEffect);
            }
            case "heal" -> {
                LivingEntity entity = who(a, ctx);
                if (entity != null) entity.heal("full".equals(str(a, "amount", "")) ? entity.getMaxHealth() : (float) num(a, "amount", 4));
            }
            case "feed" -> {
                if (player == null) return;
                int amount = "full".equals(str(a, "amount", "")) ? 20 : integer(a, "amount", 4);
                player.getFoodData().setFoodLevel(Math.min(20, player.getFoodData().getFoodLevel() + amount));
                player.getFoodData().setSaturation(Math.max(player.getFoodData().getSaturationLevel(), Math.min(20, amount)));
            }
            case "damage" -> {
                LivingEntity entity = who(a, ctx);
                if (entity != null) entity.hurtServer(level, damageSource(str(a, "type", "magic"), ctx), (float) num(a, "amount", 2));
            }
            case "ignite" -> {
                LivingEntity entity = who(a, ctx);
                if (entity != null) entity.igniteForSeconds((float) num(a, "seconds", 4));
            }
            case "extinguish" -> {
                LivingEntity entity = who(a, ctx);
                if (entity != null) entity.clearFire();
            }
            case "lightning" -> {
                Vec3 where = at(a, ctx);
                if (where == null) {
                    run(arr(a, "miss"), ctx);
                    return;
                }
                LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED);
                if (bolt != null) {
                    bolt.snapTo(where);
                    level.addFreshEntity(bolt);
                }
            }
            case "explode" -> {
                Vec3 where = at(a, ctx);
                if (where == null) {
                    run(arr(a, "miss"), ctx);
                    return;
                }
                float power = (float) Math.min(Math.max(num(a, "power", 2), 0.5), 12);
                Level.ExplosionInteraction mode = bool(a, "breaks_blocks", false) ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE;
                level.explode(bool(a, "hurts_self", false) ? null : ctx.self, where.x, where.y, where.z, power, bool(a, "fire", false), mode);
            }
            case "spawn" -> {
                Vec3 where = at(a, ctx);
                EntityType<?> type = entity(str(a, "entity", ""));
                if (where == null || type == null) {
                    if (where == null) run(arr(a, "miss"), ctx);
                    return;
                }
                int count = Math.max(1, Math.min(integer(a, "count", 1), 24));
                double spread = num(a, "spread", count > 1 ? 2 : 0);
                for (int i = 0; i < count; i++) {
                    Vec3 spot = where.add((level.getRandom().nextDouble() - 0.5) * 2 * spread, 0, (level.getRandom().nextDouble() - 0.5) * 2 * spread);
                    Entity spawned = type.spawn(level, BlockPos.containing(spot), EntitySpawnReason.TRIGGERED);
                    if (spawned != null && i == 0) ctx.target = spawned;
                }
            }
            case "shoot" -> shoot(a, ctx);
            case "teleport" -> teleport(a, ctx);
            case "save_position" -> {
                if (player != null) ShardEngine.savePosition(player, str(a, "name", "home"));
            }
            case "launch" -> {
                LivingEntity entity = who(a, ctx);
                if (entity == null) return;
                Vec3 look = (ctx.self != null ? ctx.self : entity).getLookAngle();
                double forward = num(a, "forward", 0);
                Vec3 motion = new Vec3(look.x * forward, num(a, "up", 0) + look.y * forward * (bool(a, "follow_look", false) ? 1 : 0), look.z * forward);
                entity.setDeltaMovement(bool(a, "add", false) ? entity.getDeltaMovement().add(motion) : motion);
                Compat.syncVelocity(entity);
                entity.resetFallDistance();
            }
            case "give" -> {
                if (player == null) return;
                Item item = item(str(a, "item", ""));
                if (item == Items.AIR) return;
                int count = Math.max(1, Math.min(integer(a, "count", 1), 640));
                while (count > 0) {
                    ItemStack stack = new ItemStack(item, Math.min(count, item.getDefaultMaxStackSize()));
                    count -= stack.getCount();
                    if (!player.addItem(stack)) player.spawnAtLocation(level, stack);
                }
            }
            case "take" -> {
                if (player == null) return;
                Item item = item(str(a, "item", ""));
                int wanted = Math.max(1, integer(a, "count", 1));
                if (count(player, item) < wanted) {
                    run(arr(a, "else"), ctx);
                    if (!has(a, "else")) ctx.stopped = true;
                    return;
                }
                for (int slot = 0; slot < player.getInventory().getContainerSize() && wanted > 0; slot++) {
                    ItemStack stack = player.getInventory().getItem(slot);
                    if (!stack.is(item)) continue;
                    int used = Math.min(wanted, stack.getCount());
                    stack.shrink(used);
                    wanted -= used;
                }
            }
            case "xp" -> {
                if (player == null) return;
                if (has(a, "levels")) player.giveExperienceLevels(integer(a, "levels", 1));
                else player.giveExperiencePoints(integer(a, "points", 5));
            }
            case "particles" -> {
                Vec3 where = at(a, ctx);
                ParticleType<?> type = BuiltInRegistries.PARTICLE_TYPE.getOptional(Json.ref(str(a, "particle", "flame"), Set.of())).orElse(null);
                if (where == null || !(type instanceof ParticleOptions options)) return;
                double spread = num(a, "spread", 0.3);
                level.sendParticles(options, where.x, where.y + num(a, "height", 1), where.z, Math.max(1, Math.min(integer(a, "count", 12), 300)), spread, spread, spread, num(a, "speed", 0.02));
            }
            case "sound" -> {
                Vec3 where = at(a, ctx);
                SoundEvent sound = BuiltInRegistries.SOUND_EVENT.getOptional(Json.ref(str(a, "sound", ""), Set.of())).orElse(null);
                if (where != null && sound != null) level.playSound(null, where.x, where.y, where.z, sound, SoundSource.PLAYERS, (float) num(a, "volume", 1), (float) num(a, "pitch", 1));
            }
            case "set_block" -> {
                Vec3 where = at(a, ctx);
                Block block = block(str(a, "block", ""));
                if (where == null || block == null) {
                    if (where == null) run(arr(a, "miss"), ctx);
                    return;
                }
                BlockPos pos = BlockPos.containing(where);
                if (level.isOutsideBuildHeight(pos)) return;
                if (bool(a, "only_air", false) && !level.getBlockState(pos).isAir()) return;
                if (level.getBlockState(pos).getDestroySpeed(level, pos) < 0) return;
                level.setBlockAndUpdate(pos, block.defaultBlockState());
            }
            case "break_block" -> {
                Vec3 where = at(a, ctx);
                if (where == null) {
                    run(arr(a, "miss"), ctx);
                    return;
                }
                BlockPos pos = BlockPos.containing(where);
                BlockState state = level.getBlockState(pos);
                if (state.isAir() || state.getDestroySpeed(level, pos) < 0) return;
                level.destroyBlock(pos, bool(a, "drop", true), ctx.self);
            }
            case "damage_item" -> {
                if (ctx.self != null && !ctx.stack.isEmpty()) ctx.stack.hurtAndBreak(Math.max(1, integer(a, "amount", 1)), ctx.self, EquipmentSlot.MAINHAND);
            }
            case "consume_item" -> {
                if (!ctx.stack.isEmpty() && (player == null || !player.isCreative())) ctx.stack.shrink(Math.max(1, integer(a, "count", 1)));
            }
            case "cooldown" -> {
                if (player != null && !ctx.stack.isEmpty()) player.getCooldowns().addCooldown(ctx.stack, Math.max(1, integer(a, "ticks", 20)));
            }
            case "set_var" -> {
                if (player != null) ShardEngine.setVar(player, str(a, "name", "value"), num(a, "value", 0));
            }
            case "add_var" -> {
                if (player == null) return;
                double next = ShardEngine.getVar(player, str(a, "name", "value")) + num(a, "value", 1);
                if (has(a, "min")) next = Math.max(next, num(a, "min", 0));
                if (has(a, "max")) next = Math.min(next, num(a, "max", 0));
                ShardEngine.setVar(player, str(a, "name", "value"), next);
            }
            case "if" -> run(arr(a, test(obj(a, "condition"), ctx) ? "then" : "else"), ctx);
            case "chance" -> run(arr(a, level.getRandom().nextDouble() * 100 < num(a, "percent", 50) ? "then" : "else"), ctx);
            case "nearby" -> {
                Vec3 where = at(a, ctx);
                if (where == null) return;
                double radius = Math.min(Math.max(num(a, "radius", 6), 1), 48);
                String kind = str(a, "kind", "mobs");
                int limit = Math.max(1, Math.min(integer(a, "limit", 30), 100));
                net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(where, where).inflate(radius);
                for (LivingEntity found : level.getEntitiesOfClass(LivingEntity.class, box, e -> e != ctx.self && e.isAlive() && entityMatches(e, kind))) {
                    if (limit-- <= 0) break;
                    Ctx each = ctx.fork();
                    each.target = found;
                    run(arr(a, "each"), each);
                }
            }
            case "delay" -> {
                Ctx later = ctx.fork();
                later.depth = 0;
                QUEUE.add(new Delayed(level.getServer().overworld().getGameTime() + Math.max(1, Math.min(integer(a, "ticks", 20), 20 * 60 * 10)), arr(a, "then"), later));
            }
            case "command" -> {
                if (ctx.self == null) return;
                String command = fill(str(a, "run", ""), ctx).trim();
                if (command.isEmpty()) return;
                level.getServer().getCommands().performPrefixedCommand(
                        ctx.self.createCommandSourceStackForNameResolution(level).withPermission(PermissionSet.ALL_PERMISSIONS).withSuppressedOutput(), command);
            }
            case "stop" -> ctx.stopped = true;
            case "look_target" -> {
                LivingEntity viewer = player != null ? player : ctx.self;
                if (viewer == null) return;
                HitResult hit = ProjectileUtil.getHitResultOnViewVector(viewer, e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator(), Math.min(num(a, "range", 24), 96));
                if (hit instanceof EntityHitResult entityHit) {
                    Ctx found = ctx.fork();
                    found.target = entityHit.getEntity();
                    found.point = entityHit.getLocation();
                    if (!run(arr(a, "then"), found)) ctx.stopped = true;
                } else {
                    run(arr(a, "miss"), ctx);
                }
            }
            case "find_block" -> {
                if (ctx.self == null) return;
                int radius = Math.max(1, Math.min(integer(a, "radius", 12), 20));
                JsonArray wanted = arr(a, "blocks");
                BlockPos origin = ctx.self.blockPosition();
                BlockPos best = null;
                for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-radius, -radius, -radius), origin.offset(radius, radius, radius))) {
                    if (level.isOutsideBuildHeight(pos)) continue;
                    if (!blockMatchesAny(level.getBlockState(pos), wanted)) continue;
                    if (best == null || pos.distSqr(origin) < best.distSqr(origin)) best = pos.immutable();
                }
                if (best == null) {
                    run(arr(a, "miss"), ctx);
                    return;
                }
                Ctx found = ctx.fork();
                found.block = best;
                found.point = Vec3.atCenterOf(best);
                run(arr(a, "then"), found);
            }
            case "attribute" -> attribute(a, ctx);
            case "flight" -> {
                // Cheat-only: works in mods that carry the single-player lock, nowhere else.
                if (player == null || !ShardEngine.LOCKED) return;
                boolean on = switch (str(a, "mode", "toggle")) {
                    case "on" -> true;
                    case "off" -> false;
                    default -> !player.getAbilities().mayfly;
                };
                if (player.isCreative() || player.isSpectator()) return;
                player.getAbilities().mayfly = on;
                if (!on) player.getAbilities().flying = false;
                player.onUpdateAbilities();
                ShardEngine.setVar(player, "flight", on ? 1 : 0);
            }
            case "god" -> {
                if (player == null || !ShardEngine.LOCKED) return;
                boolean on = switch (str(a, "mode", "toggle")) {
                    case "on" -> true;
                    case "off" -> false;
                    default -> ShardEngine.getVar(player, "god") == 0;
                };
                ShardEngine.setVar(player, "god", on ? 1 : 0);
            }
            default -> {
            }
        }
    }

    private static void shoot(JsonObject a, Ctx ctx) {
        LivingEntity shooter = ctx.self;
        if (shooter == null) return;
        ServerLevel level = ctx.level;
        Vec3 look = shooter.getLookAngle();
        float speed = (float) Math.min(Math.max(num(a, "speed", 1.5), 0.1), 6);
        switch (str(a, "projectile", "snowball")) {
            case "fireball" -> {
                LargeFireball fireball = new LargeFireball(level, shooter, look.scale(speed), Math.max(0, Math.min(integer(a, "power", 1), 6)));
                fireball.setPos(shooter.getEyePosition().add(look.scale(1.2)));
                level.addFreshEntity(fireball);
            }
            case "small_fireball" -> {
                SmallFireball fireball = new SmallFireball(level, shooter, look.scale(speed));
                fireball.setPos(shooter.getEyePosition().add(look.scale(1.2)));
                level.addFreshEntity(fireball);
            }
            case "tnt" -> {
                Vec3 start = shooter.getEyePosition().add(look);
                PrimedTnt tnt = new PrimedTnt(level, start.x, start.y, start.z, shooter);
                tnt.setFuse(Math.max(1, Math.min(integer(a, "fuse", 40), 200)));
                tnt.setDeltaMovement(look.scale(speed * 0.6));
                level.addFreshEntity(tnt);
            }
            case "arrow" -> Projectile.spawnProjectileFromRotation(
                    (lvl, owner, ammo) -> new Arrow(lvl, owner, ammo, null), level, new ItemStack(Items.ARROW), shooter, 0.0f, speed * 1.6f, 1.0f);
            default -> Projectile.spawnProjectileFromRotation(Snowball::new, level, new ItemStack(Items.SNOWBALL), shooter, 0.0f, speed, 1.0f);
        }
    }

    private static void teleport(JsonObject a, Ctx ctx) {
        LivingEntity entity = who(a, ctx);
        if (entity == null) return;
        String to = str(a, "to", "look");
        if ("saved".equals(to)) {
            if (!(entity instanceof ServerPlayer player) || !ShardEngine.teleportToSaved(player, str(a, "name", "home"))) run(arr(a, "miss"), ctx);
            return;
        }
        Vec3 where = switch (to) {
            case "up" -> entity.position().add(0, num(a, "blocks", 10), 0);
            case "forward" -> entity.position().add(entity.getLookAngle().multiply(1, 0, 1).normalize().scale(num(a, "blocks", 8)));
            case "target" -> ctx.target != null ? ctx.target.position() : null;
            case "point" -> ctx.point;
            default -> {
                BlockHitResult hit = ray(ctx, num(a, "range", 48));
                yield hit == null ? null : Vec3.atBottomCenterOf(hit.getBlockPos().relative(hit.getDirection()));
            }
        };
        if (where == null) {
            run(arr(a, "miss"), ctx);
            return;
        }
        entity.teleportTo(where.x, where.y, where.z);
        entity.resetFallDistance();
    }

    private static void attribute(JsonObject a, Ctx ctx) {
        LivingEntity entity = who(a, ctx);
        String name = str(a, "attribute", "movement_speed");
        Optional<Holder.Reference<Attribute>> holder = BuiltInRegistries.ATTRIBUTE.get(Identifier.withDefaultNamespace(name));
        if (entity == null || holder.isEmpty()) return;
        AttributeInstance instance = entity.getAttribute(holder.get());
        if (instance == null) return;
        Identifier id = Identifier.fromNamespaceAndPath(ShardEngine.MOD_ID, "boost_" + name + "_" + str(a, "key", "a"));
        if (bool(a, "remove", false)) {
            instance.removeModifier(id);
            return;
        }
        AttributeModifier.Operation operation = switch (str(a, "operation", "add")) {
            case "multiply" -> AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
            case "multiply_base" -> AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
            default -> AttributeModifier.Operation.ADD_VALUE;
        };
        instance.addOrUpdateTransientModifier(new AttributeModifier(id, num(a, "amount", 0.1), operation));
        if (entity instanceof ServerPlayer player && !bool(a, "permanent", false)) {
            long until = ctx.level.getServer().overworld().getGameTime() + Math.max(2, integer(a, "ticks", 40));
            MODIFIER_EXPIRY.computeIfAbsent(player.getUUID(), key -> new HashMap<>()).put(id, until);
        }
    }

    private Actions() {}
}
