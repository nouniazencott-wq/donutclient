package shardmods.shard_dev;

import com.google.gson.JsonArray;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;

/** A status effect that runs an action list on whoever has it, every so often. */
final class EngineEffect extends MobEffect {
    private final int every;
    private final JsonArray actions;

    EngineEffect(MobEffectCategory category, int color, int every, JsonArray actions) {
        super(category, color);
        this.every = Math.max(1, every);
        this.actions = actions;
    }

    @Override
    public boolean applyEffectTick(ServerLevel level, LivingEntity entity, int amplifier) {
        Ctx ctx = new Ctx(level, entity instanceof ServerPlayer player ? player : null, entity);
        Actions.run(actions, ctx);
        return true;
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) {
        return duration % every == 0;
    }
}
