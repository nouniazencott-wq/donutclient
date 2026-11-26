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
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.ChickenRenderer;
import net.minecraft.client.renderer.entity.CowRenderer;
import net.minecraft.client.renderer.entity.CreeperRenderer;
import net.minecraft.client.renderer.entity.HuskRenderer;
import net.minecraft.client.renderer.entity.PigRenderer;
import net.minecraft.client.renderer.entity.SkeletonRenderer;
import net.minecraft.client.renderer.entity.SpiderRenderer;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;

/** The client half of the engine: key presses, the HUD, and how the mod's mobs are drawn. */
public final class ShardEngineClient implements ClientModInitializer {
    private static final List<KeyMapping> KEYS = new ArrayList<>();

    @SuppressWarnings("unchecked")
    private static <T extends Entity> EntityType<T> typed(EntityType<?> type) {
        return (EntityType<T>) type;
    }

    /** For cheat mods: only inside your own single-player world that is not open to LAN. */
    private static boolean open() {
        if (!ShardEngine.LOCKED) return true;
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        return mc.hasSingleplayerServer() && server != null && !server.isPublished();
    }

    @Override
    public void onInitializeClient() {
        JsonObject def = ShardEngine.DEF;

        for (Map.Entry<String, String> mob : ShardEngine.MOB_LIKE.entrySet()) {
            EntityType<?> type = ShardEngine.MOB_TYPES.get(mob.getKey());
            switch (mob.getValue()) {
                case "husk" -> EntityRendererRegistry.register(ShardEngineClient.<Husk>typed(type), HuskRenderer::new);
                case "skeleton" -> EntityRendererRegistry.register(ShardEngineClient.<Skeleton>typed(type), SkeletonRenderer::new);
                case "spider" -> EntityRendererRegistry.register(ShardEngineClient.<Spider>typed(type), SpiderRenderer::new);
                case "creeper" -> EntityRendererRegistry.register(ShardEngineClient.<Creeper>typed(type), CreeperRenderer::new);
                case "cow" -> EntityRendererRegistry.register(ShardEngineClient.<Cow>typed(type), CowRenderer::new);
                case "pig" -> EntityRendererRegistry.register(ShardEngineClient.<Pig>typed(type), PigRenderer::new);
                case "chicken" -> EntityRendererRegistry.register(ShardEngineClient.<Chicken>typed(type), ChickenRenderer::new);
                default -> EntityRendererRegistry.register(ShardEngineClient.<Zombie>typed(type), ZombieRenderer::new);
            }
        }

        JsonArray keys = arr(def, "keys");
        if (!keys.isEmpty()) {
            KeyMapping.Category category = KeyMapping.Category.register(ShardEngine.id("main"));
            for (JsonElement element : keys) {
                JsonObject key = element.getAsJsonObject();
                KEYS.add(KeyMappingHelper.registerKeyMapping(new KeyMapping(
                        "key." + ShardEngine.MOD_ID + "." + str(key, "id", "key"), InputConstants.Type.KEYBOARD, keyCode(str(key, "key", "")), category)));
            }
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                for (int i = 0; i < KEYS.size(); i++) {
                    while (KEYS.get(i).consumeClick()) {
                        if (client.player == null || !open() || !ClientPlayNetworking.canSend(ShardEngine.KeyPayload.TYPE)) continue;
                        ClientPlayNetworking.send(new ShardEngine.KeyPayload(i));
                    }
                }
            });
        }

        JsonArray hud = arr(def, "hud");
        if (!hud.isEmpty()) {
            HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, ShardEngine.id("hud"), (graphics, delta) -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player == null || mc.gui.hud.isHidden() || !open()) return;
                try {
                    drawHud(graphics, mc, hud);
                } catch (RuntimeException error) {
                    ShardEngine.problem("hud", error);
                }
            });
        }
    }

    private static int keyCode(String name) {
        String key = name.trim().toLowerCase(java.util.Locale.ROOT);
        String full = switch (key) {
            case "" -> null;
            case "shift" -> "key.keyboard.left.shift";
            case "ctrl", "control" -> "key.keyboard.left.control";
            case "alt" -> "key.keyboard.left.alt";
            default -> "key.keyboard." + key.replace(' ', '.');
        };
        if (full == null) return InputConstants.UNKNOWN.getValue();
        try {
            return InputConstants.getKey(full).getValue();
        } catch (RuntimeException unknown) {
            return InputConstants.UNKNOWN.getValue();
        }
    }

    // ---- HUD -----------------------------------------------------------------------------

    private static double variable(LocalPlayer player, String name) {
        if (ShardEngine.VARS == null) return 0;
        Map<String, Double> vars = player.getAttached(ShardEngine.VARS);
        return vars == null ? 0 : vars.getOrDefault(name, 0.0);
    }

    private static boolean wearing(LocalPlayer player, Item item) {
        for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            if (player.getItemBySlot(slot).is(item)) return true;
        }
        return false;
    }

    private static boolean shows(JsonObject condition, LocalPlayer player) {
        if (condition == null) return true;
        for (Map.Entry<String, JsonElement> entry : condition.entrySet()) {
            JsonElement value = entry.getValue();
            boolean flag = !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean() || value.getAsBoolean();
            boolean ok = switch (entry.getKey()) {
                case "holding" -> player.getMainHandItem().is(Actions.item(value.getAsString())) || player.getOffhandItem().is(Actions.item(value.getAsString()));
                case "wearing" -> {
                    boolean all = true;
                    for (JsonElement piece : arr(condition, "wearing")) all &= wearing(player, Actions.item(piece.getAsString()));
                    yield all;
                }
                case "sneaking" -> player.isShiftKeyDown() == flag;
                case "sprinting" -> player.isSprinting() == flag;
                case "in_water" -> player.isInWater() == flag;
                case "health_below" -> player.getHealth() < value.getAsDouble();
                case "health_above" -> player.getHealth() > value.getAsDouble();
                case "var" -> {
                    if (!value.isJsonObject()) yield true;
                    JsonObject spec = value.getAsJsonObject();
                    double current = variable(player, str(spec, "name", ""));
                    yield (!has(spec, "equals") || current == num(spec, "equals", 0)) && (!has(spec, "min") || current >= num(spec, "min", 0)) && (!has(spec, "max") || current <= num(spec, "max", 0));
                }
                case "not" -> !value.isJsonObject() || !shows(value.getAsJsonObject(), player);
                default -> true;
            };
            if (!ok) return false;
        }
        return true;
    }

    private static String whole(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static String value(String key, Minecraft mc) {
        LocalPlayer player = mc.player;
        ItemStack held = player.getMainHandItem();
        if (key.startsWith("var:")) return whole(variable(player, key.substring(4)));
        return switch (key) {
            case "player" -> player.getName().getString();
            case "x" -> Integer.toString(player.blockPosition().getX());
            case "y" -> Integer.toString(player.blockPosition().getY());
            case "z" -> Integer.toString(player.blockPosition().getZ());
            case "fps" -> Integer.toString(mc.getFps());
            case "health" -> whole(Math.ceil(player.getHealth()));
            case "max_health" -> whole(player.getMaxHealth());
            case "hunger" -> Integer.toString(player.getFoodData().getFoodLevel());
            case "armor" -> Integer.toString(player.getArmorValue());
            case "level" -> Integer.toString(player.experienceLevel);
            case "direction" -> player.getDirection().getName();
            case "held" -> held.isEmpty() ? "" : held.getHoverName().getString();
            case "durability" -> held.isDamageableItem() ? Integer.toString(held.getMaxDamage() - held.getDamageValue()) : "";
            case "max_durability" -> held.isDamageableItem() ? Integer.toString(held.getMaxDamage()) : "";
            case "speed" -> whole(Math.round(player.getDeltaMovement().horizontalDistance() * 200) / 10.0);
            case "target" -> mc.hitResult instanceof EntityHitResult hit ? hit.getEntity().getName().getString() : "";
            case "target_health" -> mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof LivingEntity living ? whole(Math.ceil(living.getHealth())) : "";
            default -> null;
        };
    }

    private static String fill(String template, Minecraft mc) {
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
            String replaced = value(template.substring(open + 1, close), mc);
            out.append(replaced != null ? replaced : template.substring(open, close + 1));
            i = close + 1;
        }
        return out.toString();
    }

    private static void drawHud(GuiGraphicsExtractor graphics, Minecraft mc, JsonArray hud) {
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        int line = mc.font.lineHeight + 4;
        int[] used = new int[6];
        for (JsonElement element : hud) {
            JsonObject entry = element.getAsJsonObject();
            if (!shows(obj(entry, "if"), mc.player)) continue;
            String text = fill(str(entry, "text", ""), mc).trim();
            if (text.isEmpty() || (bool(entry, "hide_when_empty", true) && text.endsWith(":"))) continue;
            int textWidth = mc.font.width(text);
            int x;
            int y;
            int slot;
            switch (str(entry, "anchor", "top_left")) {
                case "top_right" -> { slot = 1; x = width - textWidth - 6; y = 6 + used[slot] * line; }
                case "bottom_left" -> { slot = 2; x = 6; y = height - 6 - line - used[slot] * line; }
                case "bottom_right" -> { slot = 3; x = width - textWidth - 6; y = height - 6 - line - used[slot] * line; }
                case "top_center" -> { slot = 4; x = (width - textWidth) / 2; y = 6 + used[slot] * line; }
                case "above_hotbar" -> { slot = 5; x = (width - textWidth) / 2; y = height - 62 - used[slot] * line; }
                default -> { slot = 0; x = 6; y = 6 + used[slot] * line; }
            }
            used[slot]++;
            x += integer(entry, "dx", 0);
            y += integer(entry, "dy", 0);
            if (bool(entry, "background", true)) graphics.fill(x - 3, y - 2, x + textWidth + 3, y + mc.font.lineHeight + 1, 0x90000000);
            Integer color = Actions.color(str(entry, "color", "white"));
            graphics.text(mc.font, text, x, y, 0xFF000000 | (color == null ? 0xFFFFFF : color));
        }
    }
}
