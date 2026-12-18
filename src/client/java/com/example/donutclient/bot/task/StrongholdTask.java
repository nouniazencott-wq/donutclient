package com.example.donutclient.bot.task;

import com.example.donutclient.bot.Bot;
import com.example.donutclient.bot.path.Goal;
import com.example.donutclient.bot.path.Nav;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Finds the stronghold, fills the End portal frame with eyes and jumps in. */
public final class StrongholdTask extends Task {
    private enum S { LOCATE, TRAVEL, FIND_ROOM, FILL, ENTER }

    private S state = S.LOCATE;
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
        if (bot.feet().getY() <= level + 6) bot.memory.strongholdDeep = true;
        else if (bot.feet().getY() > 50) bot.memory.strongholdDeep = false;
        if (bot.memory.strongholdDeep || deepFails > 5) { deepGoal = null; landGoal = null; return false; }
        if (dive == null) bot.setStatus("getting underground to reach the stronghold");
        if (dive != null) { diveTick(); return true; }
        // From open water there is nowhere to dig: find dry land, or a shallow bit of sea bed to dig into.
        boolean afloat = bot.player().isInWater() && bot.feet().getY() >= 50;
        wetTicks = afloat ? wetTicks + 1 : 0;
        if (deepGoal != null && wetTicks > 60) { deepGoal = null; bot.nav.reset(); }
        if (landGoal == null && deepGoal == null && afloat) {
            BlockPos f = bot.feet();
            BlockPos best = null;
            double bestC = Double.MAX_VALUE;
            var lv = bot.level();
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int dx = -128; dx <= 128; dx += 4) {
                for (int dz = -128; dz <= 128; dz += 4) {
                    int x = f.getX() + dx, z = f.getZ() + dz;
                    if (!lv.getChunkSource().hasChunk(x >> 4, z >> 4)) continue;
                    int y = lv.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
                    while (y > 30 && !lv.getBlockState(m.set(x, y, z)).isCollisionShapeFullBlock(lv, m)) y--;
                    BlockPos p = new BlockPos(x, y, z);
                    if (badSites.contains(p.asLong())) continue;
                    BlockState top = lv.getBlockState(p), above = lv.getBlockState(p.above());
                    if (!top.isCollisionShapeFullBlock(lv, p) || top.is(Blocks.MAGMA_BLOCK)) continue;
                    double cost = Math.sqrt((double) dx * dx + (double) dz * dz);
                    if (y < 62 || !above.getFluidState().isEmpty()) {
                        int depth = 62 - y;
                        // A dive: only where it is shallow enough to get down, dig in and seal up on one breath.
                        if (depth > 13 || !above.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) continue;
                        BlockPos side = p.east();
                        if (!lv.getBlockState(side).isCollisionShapeFullBlock(lv, side) || lv.getBlockState(side).is(Blocks.MAGMA_BLOCK)) continue;
                        if (!lv.getBlockState(p.below()).isCollisionShapeFullBlock(lv, p.below())
                                || !lv.getBlockState(p.below(2)).isCollisionShapeFullBlock(lv, p.below(2))) continue;
                        boolean tight = true;
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            for (int k = 0; k <= 2 && tight; k++) {
                                BlockPos w = p.relative(d).below(k);
                                BlockState ws = lv.getBlockState(w);
                                if (!ws.isCollisionShapeFullBlock(lv, w) || ws.getBlock() instanceof net.minecraft.world.level.block.Fallable && k == 0
                                        && !lv.getBlockState(w.above()).is(Blocks.WATER)) tight = false;
                            }
                        }
                        if (!tight) continue;
                        // Stone is quick to dig under water; sand and gravel are slow by hand.
                        if (top.getBlock() instanceof net.minecraft.world.level.block.Fallable) cost += 25;
                        cost += 12 * depth + 30;
                    }
                    if (cost < bestC) { bestC = cost; best = p; }
                }
            }
            bot.dbg("deep: site search from " + f.toShortString() + " -> " + best + " fails=" + deepFails);
            if (best != null) {
                landGoal = Goal.xz(best.getX(), best.getZ(), best.getY() >= 62 ? 1.5 : 0.8);
                landSite = best;
                landTries++;
            } else if (++noSite > 3) {
                // Nothing in view: look further along the coast of wherever we came from.
                noSite = 0;
                double ang = (landTries++) * 2.4;
                landGoal = Goal.xz(f.getX() + (int) (Math.cos(ang) * 150), f.getZ() + (int) (Math.sin(ang) * 150), 10);
                landSite = null;
            }
        }
        if (landGoal != null) {
            Nav.Status st = bot.nav.goTo(landGoal);
            if (st == Nav.Status.DONE && landSite != null && landSite.getY() < 62) {
                landGoal = null;
                dive = landSite;
                divePhase = 0;
                diveTicks = 0;
                return true;
            }
            if (st != Nav.Status.RUNNING) { bot.dbg("deep: land nav " + st + " at " + bot.feet().toShortString()); landGoal = null; if (st == Nav.Status.FAILED || landTries > 4) deepFails++; }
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
        if (st != Nav.Status.RUNNING || ticks % 600 == 0) bot.dbg("deep: dig nav " + st + " at " + bot.feet().toShortString());
        if (st == Nav.Status.FAILED) {
            // No way down from here (open water all round?): move off a little and try again.
            deepFails++;
            deepGoal = null;
        } else if (st == Nav.Status.DONE) deepGoal = null;
        return true;
    }

    /** A waypoint that takes the straight line to the stronghold around the monument, or null if it is clear. */
    private BlockPos detour(BlockPos from) {
        BlockPos monument = bot.memory.monument;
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

    private BlockPos lastMonument;
    private BlockPos landSite, dive;
    private int wetTicks;
    private int divePhase, diveTicks, noSite, lastDivePhase = -1;
    private final java.util.Set<Long> badSites = new java.util.HashSet<>();

    /**
     * Getting into the sea bed on one breath: dive, put a block beside the spot, dig two down,
     * then cap the hole from inside so the water in it drains away.
     */
    private void diveTick() {
        var p = bot.player();
        var lv = bot.level();
        BlockPos h0 = dive, h1 = dive.below(), cap = dive.above(), helper = cap.east();
        double cx = dive.getX() + 0.5, cz = dive.getZ() + 0.5;
        double off = Math.hypot(p.getX() - cx, p.getZ() - cz);
        diveTicks++;
        bot.reflex.noSurface = true;
        if (divePhase != lastDivePhase) { bot.dbg("deep: dive phase " + divePhase + " air " + p.getAirSupply() + " at " + p.position()); lastDivePhase = divePhase; }
        bot.setStatus("diving to dig into the sea bed");
        boolean abort = (divePhase >= 1 && divePhase <= 3 && p.getAirSupply() < 50) || diveTicks > 20 * 60;
        if (abort && divePhase != 9) { bot.dbg("deep: dive given up at phase " + divePhase + " air " + p.getAirSupply()); badSites.add(dive.asLong()); divePhase = 9; }
        switch (divePhase) {
            case 0 -> { // a full breath first, right above the spot
                bot.reflex.noSurface = false;
                bot.input.jump = true;
                if (off > 0.35) { bot.act.faceXZ(cx, cz); bot.input.forward = true; }
                if (p.getAirSupply() >= p.getMaxAirSupply() - 5 && off < 0.6 && diveTicks > 20) divePhase = 1;
            }
            case 1 -> { // down
                bot.input.sneak = true;
                if (off > 0.25) { bot.act.faceXZ(cx, cz); bot.input.forward = true; }
                BlockPos f = bot.feet();
                BlockState in = lv.getBlockState(f);
                if (!in.getFluidState().isEmpty() && !in.is(Blocks.WATER)) bot.act.breakBlock(f); // kelp, sea grass
                if (p.getY() <= cap.getY() + 0.3 && off < 0.4) { divePhase = 2; }
            }
            case 2 -> { // something solid beside the spot to hang the lid on
                bot.input.sneak = true;
                if (lv.getBlockState(helper).isCollisionShapeFullBlock(lv, helper) || bot.act.placeBlock(helper)) divePhase = 3;
            }
            case 3 -> { // dig in
                if (off > 0.25) { bot.act.faceXZ(cx, cz); bot.input.forward = true; }
                BlockPos next = !passable(h0) ? h0 : !passable(h1) ? h1 : null;
                if (next != null) { bot.act.breakBlock(next); return; }
                bot.act.stopBreaking();
                if (p.getY() <= h1.getY() + 0.2) divePhase = 4;
            }
            case 4 -> { // lid on
                if (!lv.getBlockState(cap).canBeReplaced() || bot.act.placeBlock(cap)) { divePhase = 5; diveTicks = 0; }
                else if (p.getAirSupply() < 20 && diveTicks % 40 == 0) bot.dbg("deep: lid not on yet, air " + p.getAirSupply());
            }
            case 5 -> { // wait for the hole to drain
                if (!p.isInWater() || diveTicks > 100) {
                    bot.dbg("deep: in the sea bed at " + bot.feet().toShortString() + " air " + p.getAirSupply());
                    dive = null;
                    bot.reflex.noSurface = false;
                }
            }
            default -> { // back up for air, then try somewhere else
                bot.reflex.noSurface = false;
                bot.act.stopBreaking();
                bot.input.jump = true;
                if (!p.isUnderWater() && p.getAirSupply() > 200) { dive = null; deepFails++; }
            }
        }
    }

    private boolean passable(BlockPos b) {
        BlockState s = bot.level().getBlockState(b);
        return s.isAir() || s.is(Blocks.WATER) || s.canBeReplaced();
    }
    /** The place has been confirmed by an eye that went down instead of away. */
    private boolean near;
    private int phase, phaseTicks, throwTries;
    private Vec3 eyeFirst, eyeLast;
    private EyeOfEnder eye;
    private Goal sideGoal;
    private boolean sawDrop;

    /**
     * Finds the stronghold the way players do: throw an eye of ender, note which way it flies,
     * step aside, throw another, and go to where the two lines cross.
     */
    private void sight() {
        var lines = bot.memory.eyeLines;
        phaseTicks++;
        switch (phase) {
            case 0 -> { // get ready: out of the water if possible, standing still
                bot.setStatus("throwing an eye of ender");
                if (bot.inv.count(Items.ENDER_EYE) == 0) return;
                if (sideGoal != null) {
                    Nav.Status st = bot.nav.goTo(sideGoal);
                    if (st == Nav.Status.RUNNING && phaseTicks < 20 * 90) return;
                    sideGoal = null;
                }
                bot.nav.reset();
                if (!bot.player().onGround() && !bot.player().isInWater()) return;
                if (!bot.inv.hold(Items.ENDER_EYE)) return;
                Vec3 fwd = Vec3.directionFromRotation(0, bot.player().getYRot());
                bot.lookOverride = bot.player().getEyePosition().add(fwd.x * 3, 2.2, fwd.z * 3);
                if (phaseTicks < 8) return;
                if (bot.act.useItem()) { phase = 1; phaseTicks = 0; eye = null; eyeFirst = eyeLast = null; }
            }
            case 1 -> { // watch it fly
                bot.setStatus("watching the eye of ender");
                if (eye == null) {
                    for (var e : bot.level().entitiesForRendering()) {
                        if (e instanceof EyeOfEnder ee && e.distanceToSqr(bot.player()) < 30 * 30) { eye = ee; break; }
                    }
                    if (eye == null) {
                        if (phaseTicks > 60) { phase = 0; phaseTicks = 0; if (++throwTries > 5) { bot.say("The eye of ender will not fly: no stronghold?"); throwTries = 0; } }
                        return;
                    }
                    eyeFirst = eye.position();
                }
                if (eye.isAlive() && !eye.isRemoved() && phaseTicks < 200) {
                    eyeLast = eye.position();
                    bot.lookOverride = eyeLast;
                    return;
                }
                Vec3 origin = eyeFirst;
                double dx = eyeLast.x - eyeFirst.x, dz = eyeLast.z - eyeFirst.z, len = Math.sqrt(dx * dx + dz * dz);
                boolean down = eyeLast.y < eyeFirst.y + 1.0;
                bot.dbg("eye flew " + String.format("%.2f", len) + " blocks, dy " + String.format("%.2f", eyeLast.y - eyeFirst.y)
                        + " from " + BlockPos.containing(origin).toShortString());
                if (down || len < 2.0) {
                    place = BlockPos.containing(eyeLast.x, bot.feet().getY(), eyeLast.z);
                    near = true;
                    bot.say("The stronghold is right below, around " + place.getX() + ", " + place.getZ());
                } else {
                    lines.add(new double[]{origin.x, origin.z, dx / len, dz / len});
                    place = cross();
                    if (place != null) bot.say("The eyes point to around " + place.getX() + ", " + place.getZ());
                }
                phase = 2;
                phaseTicks = 0;
            }
            default -> { // pick the eye up again if it survived
                bot.setStatus("picking the eye of ender back up");
                ItemEntity drop = null;
                for (var e : bot.level().entitiesForRendering()) {
                    if (e instanceof ItemEntity it && it.getItem().is(Items.ENDER_EYE) && e.distanceToSqr(bot.player()) < 40 * 40) { drop = it; break; }
                }
                if (drop != null) sawDrop = true;
                if (drop != null && phaseTicks < 20 * 40) {
                    if (bot.nav.goTo(Goal.near(drop.blockPosition(), 1.2)) != Nav.Status.FAILED) return;
                    bot.dbg("cannot reach the dropped eye at " + drop.blockPosition().toShortString());
                } else if (drop == null && !sawDrop && phaseTicks < 60) return;
                sawDrop = false;
                bot.nav.reset();
                phase = 0;
                phaseTicks = 0;
                if (place != null) { state = S.TRAVEL; goal = null; return; }
                // One line only: step well aside for the second sighting.
                double[] l = lines.get(lines.size() - 1);
                int side = lines.size() % 2 == 1 ? 1 : -1;
                sideGoal = Goal.xz((int) (l[0] - l[3] * 80 * side + l[2] * 20), (int) (l[1] + l[2] * 80 * side + l[3] * 20), 6);
            }
        }
    }

    /** Where the sight lines cross (best-conditioned pair with the newest line), or null. */
    private BlockPos cross() {
        var lines = bot.memory.eyeLines;
        if (lines.size() < 2) return null;
        double[] b = lines.get(lines.size() - 1);
        BlockPos best = null;
        double bestSin = 0.012;
        for (int i = 0; i < lines.size() - 1; i++) {
            double[] a = lines.get(i);
            double den = a[2] * b[3] - a[3] * b[2];
            if (Math.abs(den) <= bestSin) continue;
            double t = ((b[0] - a[0]) * b[3] - (b[1] - a[1]) * b[2]) / den;
            double u = ((b[0] - a[0]) * a[3] - (b[1] - a[1]) * a[2]) / den;
            if (t < 0 || u < 0 || u > 8000) continue;
            bestSin = Math.abs(den);
            best = BlockPos.containing(a[0] + a[2] * t, 64, a[1] + a[3] * t);
        }
        if (best == null && lines.size() >= 3) {
            // The lines will not cross properly: follow the newest one for a while and look again.
            best = BlockPos.containing(b[0] + b[2] * 300, 64, b[1] + b[3] * 300);
        }
        return best;
    }

    public StrongholdTask(Bot bot) { super(bot); }

    @Override
    public void onInterrupted() {
        super.onInterrupted();
        state = S.LOCATE;
        goal = null;
        phase = 0;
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
                if (bot.memory.strongholdPortal != null) { place = bot.memory.strongholdPortal; near = true; state = S.TRAVEL; goal = null; return false; }
                if (bot.level().dimension() != Level.OVERWORLD) return false;
                sight();
            }
            case TRAVEL -> {
                BlockPos f = bot.feet();
                double dx = f.getX() - place.getX(), dz = f.getZ() - place.getZ();
                bot.setStatus("travelling to the stronghold (" + (int) Math.sqrt(dx * dx + dz * dz) / 25 * 25 + " blocks)");
                boolean sure = near || bot.inv.count(Items.ENDER_EYE) <= 12;
                if (dx * dx + dz * dz < (sure ? 20 * 20 : 5 * 5)) {
                    goal = null;
                    bot.nav.reset();
                    // Not yet confirmed by an eye going down? Throw another one here.
                    if (sure) state = S.FIND_ROOM;
                    else { state = S.LOCATE; phase = 0; }
                    return false;
                }
                if (bot.memory.monument != lastMonument) { lastMonument = bot.memory.monument; goal = null; }
                if (goal == null) {
                    BlockPos via = detour(f);
                    goal = via != null ? Goal.xz(via.getX(), via.getZ(), 10) : Goal.xz(place.getX(), place.getZ(), near ? 12 : 3);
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
                // Step in from the top of the frame: the floor under the portal is a lava pool.
                boolean onFrame = Math.abs(bot.player().getY() - (center.getY() + 1)) < 0.6 && d < 3.2;
                if (!onFrame) {
                    if (goal == null) {
                        final BlockPos c0 = center;
                        goal = new Goal() {
                            public boolean at(int x, int y, int z) {
                                int ax = Math.abs(x - c0.getX()), az = Math.abs(z - c0.getZ());
                                return y == c0.getY() + 1 && Math.max(ax, az) == 2 && Math.min(ax, az) <= 1;
                            }

                            public double h(int x, int y, int z) {
                                return Math.abs(x - c0.getX()) + Math.abs(z - c0.getZ()) + Math.abs(y - c0.getY() - 1);
                            }

                            public String toString() { return "the End portal frame"; }
                        };
                    }
                    Nav.Status st = bot.nav.goTo(goal);
                    if (st == Nav.Status.FAILED) goal = null;
                    if (st != Nav.Status.DONE) return false;
                }
                bot.nav.reset();
                bot.act.faceXZ(c.x, c.z);
                bot.input.forward = true;
            }
        }
        return false;
    }
}
