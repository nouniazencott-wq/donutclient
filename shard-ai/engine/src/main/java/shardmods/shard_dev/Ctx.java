package shardmods.shard_dev;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Everything an action list can refer to while it runs. */
final class Ctx {
    final ServerLevel level;
    /** The player who caused this, if any. */
    final ServerPlayer player;
    /** Who "self" is: usually the player, but a mob for mob effects and stepping on blocks. */
    LivingEntity self;
    /** The other entity: the one that was hit, killed, looked at or found nearby. */
    Entity target;
    /** The block involved (broken, clicked, stepped on, found). */
    BlockPos block;
    /** A point picked by an action (where the player looks, a found block). */
    Vec3 point;
    /** The item being used. */
    ItemStack stack = ItemStack.EMPTY;
    /** Set by the "stop" action: the rest of the list, and the item's cooldown, are skipped. */
    boolean stopped;
    int depth;

    Ctx(ServerLevel level, ServerPlayer player, LivingEntity self) {
        this.level = level;
        this.player = player;
        this.self = self;
    }

    static Ctx of(ServerPlayer player) {
        return new Ctx(player.level(), player, player);
    }

    Ctx fork() {
        Ctx copy = new Ctx(level, player, self);
        copy.target = target;
        copy.block = block;
        copy.point = point;
        copy.stack = stack;
        copy.depth = depth;
        return copy;
    }
}
