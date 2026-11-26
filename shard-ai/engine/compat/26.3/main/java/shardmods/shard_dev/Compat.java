package shardmods.shard_dev;

import net.minecraft.world.entity.Entity;

/**
 * The few places where Minecraft 26.3 differs from the other versions the engine
 * is built for. Each version has its own copy of this class in engine/compat.
 */
final class Compat {
    static final String MINECRAFT = "26.3";

    private Compat() {}

    /** Tell the game to send this entity's new velocity to the players watching it. */
    static void syncVelocity(Entity entity) {
        entity.syncVelocity = true;
    }
}
