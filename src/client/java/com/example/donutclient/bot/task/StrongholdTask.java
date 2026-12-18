package com.example.donutclient.bot.task;

import com.example.donutclient.bot.Bot;
import com.example.donutclient.bot.Locate;
import com.example.donutclient.bot.path.Goal;
import com.example.donutclient.bot.path.Nav;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Finds the stronghold, fills the End portal frame with eyes and jumps in. */
public final class StrongholdTask extends Task {
    private enum S { LOCATE, TRAVEL, FIND_ROOM, FILL, ENTER }

    private S state = S.LOCATE;
    private Locate.Query query;
    private BlockPos place;
    private Goal goal;
    private List<BlockPos> frames;
    private BlockPos center;
    private BlockPos frame;
    private int searchIdx;
    private int ticks;
    private int travelFails;

    private Goal deepGoal, landGoal;
    private int landTries;
    private int deepFails;

    /**
     * Strongholds are often under the sea, and the bot will not dig through a sea bed (that floods
     * the shaft). So first get below ground wherever that is possible nearby, then tunnel across.
     */
    private boolean goingDeep() {
        final int level = Math.min(36, center.getY() + 30);
        if (bot.feet().getY() <= level + 6 || deepFails > 5) { deepGoal = null; landGoal = null; return false; }
        bot.setStatus("getting underground to reach the stronghold");
        // From open water there is nowhere to dig: swim to the nearest dry land first.
        if (landGoal == null && deepGoal == null && (bot.player().isInWater() || deepFails > 0)) {
            BlockPos f = bot.feet();
            BlockPos best = null;
            double bestD = Double.MAX_VALUE;
            for (int dx = -120; dx <= 120; dx += 6) {
                for (int dz = -120; dz <= 120; dz += 6) {
                    int x = f.getX() + dx, z = f.getZ() + dz;
                    if (!bot.level().getChunkSource().hasChunk(x >> 4, z >> 4)) continue;
                    int top = bot.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
                    BlockPos p = new BlockPos(x, top, z);
                    if (top < 62 || !bot.level().getFluidState(p).isEmpty() || !bot.level().getBlockState(p).isCollisionShapeFullBlock(bot.level(), p)) continue;
                    double d = (double) dx * dx + (double) dz * dz;
                    if (d < bestD) { bestD = d; best = p; }
                }
            }
            if (best != null) { landGoal = Goal.xz(best.getX(), best.getZ(), 1.5); landTries++; }
        }
        if (landGoal != null) {
            Nav.Status st = bot.nav.goTo(landGoal);
            if (st != Nav.Status.RUNNING) { landGoal = null; if (st == Nav.Status.FAILED || landTries > 4) deepFails++; }
            return true;
        }
        if (deepGoal == null) {
            deepGoal = new Goal() {
                public boolean at(int x, int y, int z) { return y <= level; }

                public double h(int x, int y, int z) { return Math.max(0, y - level) * 1.5; }

                public String toString() { return "below y " + level; }
            };
        }
        Nav.Status st = bot.nav.goTo(deepGoal);
        if (st == Nav.Status.FAILED) {
            // No way down from here (open water all round?): move off a little and try again.
            deepFails++;
            deepGoal = null;
        } else if (st == Nav.Status.DONE) deepGoal = null;
        return true;
    }

    private Locate.Query monumentQuery;
    private BlockPos monument;
    private int monumentChecked = -10000;

    /** A waypoint that takes the straight line to the stronghold around the monument, or null if it is clear. */
    private BlockPos detour(BlockPos from) {
        if (monument == null) return null;
        double px = from.getX(), pz = from.getZ(), tx = place.getX(), tz = place.getZ(), mx = monument.getX(), mz = monument.getZ();
        double vx = tx - px, vz = tz - pz, len2 = vx * vx + vz * vz;
        if (len2 < 1) return null;
        double t = ((mx - px) * vx + (mz - pz) * vz) / len2;
        if (t <= 0 || t >= 1) return null; // behind us, or beyond the stronghold
        double cx = px + vx * t, cz = pz + vz * t;
        double off = Math.sqrt((mx - cx) * (mx - cx) + (mz - cz) * (mz - cz));
        if (off > 120) return null;
        // Step sideways from the monument, on whichever side the direct line already passes.
        double nx = cx - mx, nz = cz - mz, nl = Math.sqrt(nx * nx + nz * nz);
        if (nl < 1) { double l = Math.sqrt(len2); nx = -vz / l; nz = vx / l; nl = 1; }
        return BlockPos.containing(mx + nx / nl * 170, from.getY(), mz + nz / nl * 170);
    }

    public StrongholdTask(Bot bot) { super(bot); }

    @Override
    public void onInterrupted() {
        super.onInterrupted();
        state = S.LOCATE;
        query = null;
        goal = null;
    }

    @Override
    public boolean interruptible() { return state == S.TRAVEL || state == S.LOCATE; }

    private BlockState bs(BlockPos p) { return bot.level().getBlockState(p); }

    @Override
    public boolean tick() {
        if (bot.level().dimension() == Level.END) return true;
        ticks++;
        switch (state) {
            case LOCATE -> {
                bot.setStatus("locating the stronghold");
                if (bot.memory.strongholdPortal != null) { place = bot.memory.strongholdPortal; state = S.TRAVEL; goal = null; return false; }
                if (query == null) query = Locate.structure(bot, BuiltinStructures.STRONGHOLD, 150);
                if (!query.ready()) return false;
                place = query.result();
                query = null;
                if (place == null) { bot.say("Could not locate a stronghold."); return false; }
                bot.say("Stronghold is around " + place.getX() + ", " + place.getZ());
                state = S.TRAVEL;
                goal = null;
            }
            case TRAVEL -> {
                BlockPos f = bot.feet();
                double dx = f.getX() - place.getX(), dz = f.getZ() - place.getZ();
                bot.setStatus("travelling to the stronghold (" + (int) Math.sqrt(dx * dx + dz * dz) / 25 * 25 + " blocks)");
                if (dx * dx + dz * dz < 20 * 20) { state = S.FIND_ROOM; goal = null; return false; }
                // Ocean monuments on the way mean guardians: find the nearest one now and then, and swing
                // wide of it instead of swimming through.
                if (monumentQuery == null && ticks - monumentChecked > 600) {
                    monumentQuery = Locate.structure(bot, BuiltinStructures.OCEAN_MONUMENT, 40);
                    monumentChecked = ticks;
                }
                if (monumentQuery != null && monumentQuery.ready()) {
                    BlockPos m = monumentQuery.result();
                    monumentQuery = null;
                    if (m == null ? monument != null : !m.equals(monument)) { monument = m; goal = null; }
                }
                if (goal == null) {
                    BlockPos via = detour(f);
                    goal = via != null ? Goal.xz(via.getX(), via.getZ(), 10) : Goal.xz(place.getX(), place.getZ(), 12);
                }
                Nav.Status st = bot.nav.goTo(goal);
                if (st == Nav.Status.FAILED) {
                    travelFails++;
                    double ang = travelFails * 1.3;
                    goal = travelFails % 2 == 1
                            ? Goal.xz(f.getX() + (int) (Math.cos(ang) * 48), f.getZ() + (int) (Math.sin(ang) * 48), 6)
                            : null;
                } else if (st == Nav.Status.DONE) goal = null;
            }
            case FIND_ROOM -> {
                bot.setStatus("looking for the End portal room");
                if (ticks % 40 == 0 || frames == null) {
                    frames = bot.scan.find(s -> s.is(Blocks.END_PORTAL_FRAME), 8, 12);
                    if (frames.size() >= 12) {
                        long sx = 0, sy = 0, sz = 0;
                        for (BlockPos p : frames) { sx += p.getX(); sy += p.getY(); sz += p.getZ(); }
                        center = new BlockPos((int) Math.round(sx / 12.0), (int) (sy / 12), (int) Math.round(sz / 12.0));
                        bot.memory.strongholdPortal = center;
                        bot.say("Found the End portal at " + center.toShortString());
                        state = S.FILL;
                        goal = null;
                        return false;
                    }
                }
                if (goal == null) {
                    int ring = 1 + searchIdx / 8;
                    double ang = (searchIdx % 8) * Math.PI / 4;
                    goal = Goal.xz(place.getX() + (int) (Math.cos(ang) * 48 * ring), place.getZ() + (int) (Math.sin(ang) * 48 * ring), 8);
                    searchIdx++;
                }
                if (bot.nav.goTo(goal) != Nav.Status.RUNNING) goal = null;
            }
            case FILL -> {
                if (goingDeep()) return false;
                if (bs(center).is(Blocks.END_PORTAL)) { bot.memory.portalFilled = true; state = S.ENTER; goal = null; return false; }
                if (frame != null && (!bs(frame).is(Blocks.END_PORTAL_FRAME) || bs(frame).getValue(EndPortalFrameBlock.HAS_EYE))) frame = null;
                if (frame == null) {
                    frames = bot.scan.find(s -> s.is(Blocks.END_PORTAL_FRAME) && !s.getValue(EndPortalFrameBlock.HAS_EYE), 3, 12);
                    frames.removeIf(p -> p.distSqr(center) > 5 * 5);
                    bot.memory.framesMissing = frames.size();
                    if (frames.isEmpty()) { if (ticks % 40 == 0) bot.setStatus("waiting for the portal to open"); return false; }
                    if (bot.inv.count(Items.ENDER_EYE) == 0) {
                        bot.say("Out of eyes of ender: " + frames.size() + " more needed.");
                        return true; // the planner sends the bot for more
                    }
                    frame = frames.get(0);
                    goal = Goal.reach(frame, 3.4);
                }
                bot.setStatus("placing eyes of ender (" + bot.memory.framesMissing + " left)");
                if (bot.act.eyeDist(frame) <= 4.0 && bot.player().onGround()) {
                    bot.nav.reset();
                    if (bot.inv.hold(Items.ENDER_EYE)) bot.act.useOn(frame, Direction.UP);
                    return false;
                }
                if (bot.nav.goTo(goal) == Nav.Status.FAILED) { frame = null; }
            }
            case ENTER -> {
                bot.setStatus("jumping into the End portal");
                Vec3 c = Vec3.atBottomCenterOf(center);
                double dx = bot.player().getX() - c.x, dz = bot.player().getZ() - c.z;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 3.6 || Math.abs(bot.player().getY() - center.getY()) > 3) {
                    if (goal == null) goal = Goal.near(center.above(), 3.2);
                    Nav.Status st = bot.nav.goTo(goal);
                    if (st == Nav.Status.FAILED) goal = null;
                    if (st == Nav.Status.RUNNING) return false;
                }
                bot.nav.reset();
                bot.act.faceXZ(c.x, c.z);
                bot.input.forward = true;
                if (bot.player().onGround() && (bot.player().horizontalCollision || d < 3.0)) bot.input.jump = true;
            }
        }
        return false;
    }
}
