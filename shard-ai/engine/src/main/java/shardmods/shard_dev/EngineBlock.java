package shardmods.shard_dev;

import static shardmods.shard_dev.Json.arr;
import static shardmods.shard_dev.Json.bool;
import static shardmods.shard_dev.Json.has;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Every block a described mod adds. Ores drop experience; any block can react to steps and clicks. */
final class EngineBlock extends DropExperienceBlock {
    final JsonObject def;

    EngineBlock(JsonObject def, IntProvider experience, Properties properties) {
        super(experience, properties);
        this.def = def;
    }

    @Override
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        if (has(def, "on_step") && level instanceof ServerLevel serverLevel && entity instanceof LivingEntity living && !entity.isShiftKeyDown()) {
            Ctx ctx = new Ctx(serverLevel, living instanceof ServerPlayer player ? player : null, living);
            ctx.block = pos;
            ctx.point = Vec3.atCenterOf(pos);
            Actions.run(arr(def, "on_step"), ctx);
        }
        super.stepOn(level, pos, state, entity);
    }

    @Override
    public void fallOn(Level level, BlockState state, BlockPos pos, Entity entity, double fallDistance) {
        if (bool(def, "soft_landing", false)) {
            entity.resetFallDistance();
            return;
        }
        super.fallOn(level, state, pos, entity, fallDistance);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!has(def, "on_use")) return super.useWithoutItem(state, level, pos, player, hit);
        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            if (!Lock.open(serverLevel)) return InteractionResult.PASS;
            Ctx ctx = Ctx.of(serverPlayer);
            ctx.block = pos;
            ctx.point = Vec3.atCenterOf(pos);
            Actions.run(arr(def, "on_use"), ctx);
        }
        return InteractionResult.SUCCESS;
    }
}
