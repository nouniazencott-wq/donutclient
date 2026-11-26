package shardmods.shard_dev;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Single-player lock. A mod marked "single_player_only" (every cheat mod) does
 * nothing at all unless this says yes: not on dedicated servers, not on
 * servers you join, and not once a single-player world is opened to LAN.
 */
final class Lock {
    static boolean singlePlayer(MinecraftServer server) {
        return server != null && !server.isDedicatedServer() && server.isSingleplayer() && !server.isPublished();
    }

    /** May this mod act in this world right now? */
    static boolean open(ServerLevel level) {
        return !ShardEngine.LOCKED || (level != null && singlePlayer(level.getServer()));
    }

    static boolean open(MinecraftServer server) {
        return !ShardEngine.LOCKED || singlePlayer(server);
    }

    private Lock() {}
}
