package shardmods.shard_dev;

import static shardmods.shard_dev.Json.arr;
import static shardmods.shard_dev.Json.has;
import static shardmods.shard_dev.Json.integer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/** Every item a described mod adds: plain things, food, tools, armor, wands. */
final class EngineItem extends Item {
    final JsonObject def;

    EngineItem(JsonObject def, Properties properties) {
        super(properties);
        this.def = def;
    }

    private void afterUse(Ctx ctx, InteractionHand hand) {
        if (ctx.player == null || ctx.stack.isEmpty()) return;
        int wear = integer(def, "use_durability", 0);
        if (wear > 0) ctx.stack.hurtAndBreak(wear, ctx.player, hand);
        int cooldown = integer(def, "cooldown", 0);
        if (cooldown > 0 && !ctx.stack.isEmpty()) ctx.player.getCooldowns().addCooldown(ctx.stack, cooldown);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!has(def, "on_use")) return super.use(level, player, hand);
        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            if (!Lock.open(serverLevel)) return InteractionResult.PASS;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.stack = player.getItemInHand(hand);
            if (!Actions.run(arr(def, "on_use"), ctx)) return InteractionResult.FAIL;
            afterUse(ctx, hand);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!has(def, "on_use_block")) return super.useOn(context);
        if (context.getLevel() instanceof ServerLevel serverLevel && context.getPlayer() instanceof ServerPlayer serverPlayer) {
            if (!Lock.open(serverLevel)) return InteractionResult.PASS;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.stack = context.getItemInHand();
            ctx.block = context.getClickedPos();
            ctx.point = context.getClickLocation();
            if (!Actions.run(arr(def, "on_use_block"), ctx)) return InteractionResult.FAIL;
            afterUse(ctx, context.getHand());
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void postHurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        super.postHurtEnemy(stack, target, attacker);
        if (has(def, "on_hit") && attacker instanceof ServerPlayer player) {
            Ctx ctx = Ctx.of(player);
            ctx.stack = stack;
            ctx.target = target;
            Actions.run(arr(def, "on_hit"), ctx);
        }
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        ItemStack result = super.finishUsingItem(stack, level, entity);
        if (has(def, "on_eat") && entity instanceof ServerPlayer player) {
            Ctx ctx = Ctx.of(player);
            ctx.stack = result;
            Actions.run(arr(def, "on_eat"), ctx);
        }
        return result;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
        for (JsonElement line : arr(def, "tooltip")) {
            if (line.isJsonPrimitive()) lines.accept(Component.literal(line.getAsString()).withColor(0xAAAAAA));
        }
    }
}
