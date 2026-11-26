package shardmods.shard_dev;

import static shardmods.shard_dev.Json.arr;
import static shardmods.shard_dev.Json.obj;
import static shardmods.shard_dev.Json.str;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Development check, off unless the game is started with -Dshard.selftest.
 * Runs every action list in the mod once with a stand-in player on a real
 * server, so a description that would misbehave shows up in the log instead of
 * in someone's world. It bypasses nothing: locked (cheat) mods stay locked.
 */
final class SelfTest {
    private static int lists;

    private static void go(JsonArray actions, Ctx ctx) {
        if (actions.isEmpty()) return;
        lists++;
        Actions.run(actions, ctx.fork());
    }

    static void run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "forceload add 0 0 15 15");
        int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, 8, 8);
        FakePlayer player = FakePlayer.get(level);
        player.snapTo(8.5, ground + 1, 8.5, 0.0f, 60.0f);
        Entity dummy = EntityTypes.PIG.spawn(level, BlockPos.containing(10.5, ground + 1, 8.5), EntitySpawnReason.TRIGGERED);
        JsonObject def = ShardEngine.DEF;
        int before = ShardEngine.problems;

        Ctx base = Ctx.of(player);
        base.target = dummy;
        base.block = BlockPos.containing(8.5, ground, 8.5);
        base.point = Vec3.atCenterOf(base.block);

        for (JsonElement element : arr(def, "items")) {
            JsonObject item = element.getAsJsonObject();
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(ShardEngine.id(str(item, "id", ""))));
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            Ctx ctx = base.fork();
            ctx.stack = stack;
            for (String hook : new String[] {"on_use", "on_use_block", "on_hit", "on_eat"}) go(arr(item, hook), ctx);
            for (String ticker : new String[] {"held", "worn"}) go(arr(obj(item, ticker), "do"), ctx);
        }
        for (JsonElement element : arr(def, "blocks")) {
            for (String hook : new String[] {"on_step", "on_use", "on_break"}) go(arr(element.getAsJsonObject(), hook), base);
        }
        for (String section : new String[] {"commands", "keys", "events", "effects"}) {
            for (JsonElement element : arr(def, section)) go(arr(element.getAsJsonObject(), "do"), base);
        }
        int spawned = 0;
        for (var mob : ShardEngine.MOB_TYPES.entrySet()) {
            if (mob.getValue().spawn(level, BlockPos.containing(6.5, ground + 1, 8.5), EntitySpawnReason.TRIGGERED) != null) spawned++;
            go(arr(ShardEngine.MOB_DEFS.get(mob.getKey()), "on_death"), base);
        }
        for (int i = 0; i < 40; i++) Actions.tick(server);
        ShardEngine.LOG.info("[shard-selftest] {}: {} action lists run, {} mobs spawned, {} problems", ShardEngine.MOD_ID, lists, spawned, ShardEngine.problems - before);
    }

    private SelfTest() {}
}
