package com.example.donutclient.bot.task;

import com.example.donutclient.bot.Bot;
import com.example.donutclient.bot.path.Goal;
import com.example.donutclient.bot.path.Nav;
import net.minecraft.client.gui.screens.WinScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The End.
 *
 * What testing showed about the dragon: it only breaks off an attack run once it has
 * seen the player and spat a fireball, so hiding makes it sit on top of the bot and
 * bite through the walls. Its breath cloud lies half a block deep on whatever level it
 * lands on, so one block up is out of it. And hits do not need line of sight.
 *
 * So the bot travels and rests deep underground, climbs each tower on an open
 * pillar with its shield toward the dragon, breaks the crystal from just below the
 * tower's rim (the tower shields it from the blast), jumps off and lands in its
 * water bucket. Breath is dodged by stepping up one block. The dragon itself is
 * fought on foot beside the fountain whenever it perches.
 */
public final class EndTask extends Task {
    private enum S { ARRIVE, TOWERS, SIEGE, EXIT }

    private enum T { TRAVEL, ASCEND, ACT, LEAP, DESCEND }

    /** How far a hit can land; the game allows about six blocks to the target's hitbox. */
    private static final double REACH = 5.3;
    /** Crystals pop on any touch, so the full server-side allowance can be used. */
    private static final double CRYSTAL_REACH = 5.9;

    private static final class Tower {
        final int cx, cz, radius, height;
        int fails;

        Tower(int cx, int cz, int radius, int height) {
            this.cx = cx;
            this.cz = cz;
            this.radius = radius;
            this.height = height;
        }

        BlockPos crystalPos() { return new BlockPos(cx, height + 1, cz); }
    }

    private static final Direction[] DIRS = {Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH};

    private S state = S.ARRIVE;
    private T tstate = T.TRAVEL;
    private int ticks, stateTicks, actTicks;
    private Goal goal;
    private List<Tower> towers;
    private Tower tower;
    private int dirIdx;

    // The shaft currently being used: its column and how high the bot's feet should end up.
    private int colX, colZ, topY;
    private boolean colSet;
    private int baseY = Integer.MIN_VALUE;
    private int digStartY = Integer.MIN_VALUE, lidTries, lidFails, ringFails;
    private boolean lidDone;
    private int shaftIdle;
    private int siegeTry;

    private MineTask restock;
    private BlockPos exitBlock;
    private boolean safePoint;
    private EquipTask equip;

    public EndTask(Bot bot) { super(bot); }

    @Override
    public void onInterrupted() {
        super.onInterrupted();
        restock = null;
        goal = null;
        bot.reflex.urgent = null;
        bot.reflex.combatEnabled = true;
        if (state == S.TOWERS || state == S.SIEGE) tstate = T.TRAVEL;
        bot.reflex.sheltered = false;
    }

    /** Between towers, underground, the planner may step in (e.g. to craft a new pickaxe). */
    @Override
    public boolean interruptible() { return safePoint; }

    private BlockState bs(BlockPos p) { return bot.level().getBlockState(p); }

    private boolean solid(BlockPos p) {
        BlockState s = bs(p);
        return !s.isAir() && !s.canBeReplaced() && s.getFluidState().isEmpty();
    }

    private void go(S s) {
        state = s;
        tstate = T.TRAVEL;
        stateTicks = 0;
        goal = null;
        colSet = false;
        bot.nav.reset();
    }

    private void step(T t) {
        tstate = t;
        actTicks = 0;
        shaftIdle = 0;
        goal = null;
        baseY = Integer.MIN_VALUE;
        digStartY = Integer.MIN_VALUE;
        lidDone = false;
        bot.nav.reset();
    }

    @Override
    public boolean tick() {
        if (bot.mc.gui.screen() instanceof WinScreen win) {
            win.onClose();
            return false;
        }
        if (bot.level().dimension() != Level.END) {
            bot.reflex.urgent = null;
            bot.reflex.combatEnabled = true;
            bot.inv.preferBlock = null;
            bot.reflex.sheltered = false;
            return true;
        }
        ticks++;
        stateTicks++;
        actTicks++;
        safePoint = false;
        bot.heartbeat = bot.tick; // progress here is slow by design; the stall detector must not send the bot wandering
        bot.reflex.sheltered = false;
        bot.reflex.topUp = false;
        // End stone is the one handy block the dragon cannot smash.
        bot.inv.preferBlock = Items.END_STONE;
        checkDragonDead();

        // The dragon cannot see into the shafts, but it can still barge into them. Its bite is an
        // ordinary melee hit, so a shield held toward it stops that too.
        EnderDragon dr = findDragon();
        if (dr != null && state != S.EXIT) {
            if (!bot.player().getOffhandItem().is(Items.SHIELD) && bot.inv.find(st -> st.is(Items.SHIELD)) >= 0
                    && bot.inv.menuIsInventory()) {
                if (equip == null) equip = new EquipTask(bot);
                if (equip.tick()) equip = null;
            }
            // (Not while digging: a raised shield slows everything else down.)
            boolean digging = tstate == T.DESCEND || (tstate == T.TRAVEL && state == S.TOWERS) || state == S.ARRIVE || restock != null;
            if (!digging && dr.distanceToSqr(bot.player()) < 40 * 40) {
                bot.reflex.holdShield = true;
                bot.lookOverride = dr.getBoundingBox().getCenter();
            }
        }

        if (ticks % 10 == 0 && (tstate == T.ACT || tstate == T.LEAP || tstate == T.DESCEND || bot.player().getHealth() < 20)) {
            StringBuilder sb = new StringBuilder();
            for (Entity e : bot.level().entitiesForRendering()) {
                if (e instanceof AreaEffectCloud c && c.distanceToSqr(bot.player()) < 30 * 30) {
                    sb.append(String.format(" cloud(%.1f,%.1f,%.1f r%.1f)", c.getX(), c.getY(), c.getZ(), c.getRadius()));
                }
            }
            LocalPlayer q = bot.player();
            bot.dbg(String.format("end %s/%s hp=%.0f pos=%.1f,%.1f,%.1f ground=%b water=%b fall=%.1f%s", state, tstate, q.getHealth(),
                    q.getX(), q.getY(), q.getZ(), q.onGround(), q.isInWater(), q.fallDistance, sb));
        }
        // Eyes on the ground: endermen only turn hostile when looked at, and nothing the bot does here
        // (digging, building, hitting, holding the shield toward the dragon) depends on where it looks.
        bot.forcePitch = 80f;
        // Out in the open, standing still to eat or to duel an enderman gets the bot killed.
        boolean exposed = state == S.TOWERS && (tstate == T.ASCEND || tstate == T.ACT || tstate == T.LEAP);
        bot.reflex.noEat = exposed || (!underCover() && inBreath());
        bot.reflex.combatEnabled = !exposed;
        // Breath comes first, even ahead of the fight-back reflex.
        bot.reflex.urgent = state != S.EXIT ? this::dodgeBreath : null;
        if (state != S.EXIT && dodgeBreath()) return false;

        if (restock != null) {
            safePoint = true;
            if (restock.tick()) restock = null;
            return false;
        }

        switch (state) {
            case ARRIVE -> arrive();
            case TOWERS -> { bot.nav.endOpenCost = 22; towers(); }
            case SIEGE -> siege();
            case EXIT -> { bot.nav.endOpenCost = 0; exit(); }
        }
        return false;
    }

    private void checkDragonDead() {
        if (bot.memory.dragonDead || ticks % 20 != 0) return;
        var server = bot.serverLevel();
        if (server != null && server.getDragonFight() != null && server.getDragonFight().hasPreviouslyKilledDragon()) {
            bot.memory.dragonDead = true;
            bot.say("The Ender Dragon is dead!");
            go(S.EXIT);
        }
    }

    // ---- staying alive in the open ------------------------------------------------------------

    private boolean underCover() { return solid(bot.feet().above(2)); }

    private boolean inBreath() {
        LocalPlayer p = bot.player();
        for (Entity e : bot.level().entitiesForRendering()) {
            if (!(e instanceof AreaEffectCloud cloud)) continue;
            double r = cloud.getRadius() + 1.0;
            double dx = p.getX() - cloud.getX(), dz = p.getZ() - cloud.getZ(), dy = p.getY() - cloud.getY();
            if (dx * dx + dz * dz < r * r && dy > -2.0 && dy < 0.8) return true;
        }
        return false;
    }

    private int dodgeBase = Integer.MIN_VALUE;
    private int runTicks;
    private double runX, runZ;

    /** Breath on the bot's level: step up one block, which is out of it. */
    private boolean dodgeBreath() {
        LocalPlayer p = bot.player();
        if (tstate == T.ASCEND && state == S.TOWERS) return false; // already going up
        if (tstate == T.LEAP && p.fallDistance > 1.5) return false; // falling: already getting out of it
        if (runTicks > 0) {
            runTicks--;
            bot.setStatus("running out of the dragon breath");
            bot.nav.reset();
            bot.act.stopBreaking();
            bot.act.faceXZ(p.getX() + runX * 5, p.getZ() + runZ * 5);
            bot.input.forward = true;
            bot.input.sprint = true;
            if (p.horizontalCollision || p.isInWater()) bot.input.jump = true;
            if (!safeRun(p.getX() + runX * 1.2, p.getZ() + runZ * 1.2)) runTicks = 0; // do not run off a ledge
            return true;
        }
        // A step-up already under way has to be finished: at the top of the hop the bot is out of the
        // cloud for a moment, and that is exactly when the block goes underfoot.
        if (dodgeBase != Integer.MIN_VALUE && !p.onGround() && !p.isInWater()) {
            if (p.getY() >= dodgeBase + 1.0) {
                bot.act.fastPlace = true;
                bot.act.placeBlock(new BlockPos(bot.feet().getX(), dodgeBase, bot.feet().getZ()));
                bot.act.fastPlace = false;
            }
            return true;
        }
        boolean inCloud = false, aboveCloud = false;
        double cdx = 0, cdz = 0;
        for (Entity e : bot.level().entitiesForRendering()) {
            if (!(e instanceof AreaEffectCloud cloud)) continue;
            double r = cloud.getRadius() + 1.0;
            double dx = p.getX() - cloud.getX(), dz = p.getZ() - cloud.getZ();
            if (dx * dx + dz * dz >= r * r) continue;
            double dy = p.getY() - cloud.getY();
            if (dy > -2.0 && dy < 0.8) { inCloud = true; cdx = dx; cdz = dz; break; }
            if (dy >= 0.8 && dy < 3.0) aboveCloud = true;
        }
        if (!inCloud && aboveCloud && p.onGround() && tstate != T.ACT && !underCover()) {
            // Perched just above it: stepping off would mean walking back in. Wait for it to fade.
            bot.setStatus("waiting above the dragon breath");
            bot.nav.reset();
            dodgeBase = Integer.MIN_VALUE;
            return true;
        }
        if (!inCloud) { dodgeBase = Integer.MIN_VALUE; return false; }
        if (tstate == T.DESCEND && lidDone) return false; // under a lid, well below it: keep digging
        if (p.isInWater()) {
            // Just landed in the water bucket: jumping does not work here. Run, and keep running
            // in one direction until well clear (see the top of this method).
            double len = Math.sqrt(cdx * cdx + cdz * cdz);
            if (len < 0.3) { cdx = -p.getX(); cdz = -p.getZ(); len = Math.max(1, Math.sqrt(cdx * cdx + cdz * cdz)); }
            runX = cdx / len;
            runZ = cdz / len;
            for (double turn : new double[]{0, 0.8, -0.8, 1.6, -1.6, 2.4, -2.4}) {
                double ax = (cdx * Math.cos(turn) - cdz * Math.sin(turn)) / len, az = (cdx * Math.sin(turn) + cdz * Math.cos(turn)) / len;
                if (safeRun(p.getX() + ax * 1.5, p.getZ() + az * 1.5) && safeRun(p.getX() + ax * 3, p.getZ() + az * 3)) {
                    runX = ax;
                    runZ = az;
                    break;
                }
            }
            runTicks = 40;
            return true;
        }
        bot.setStatus("stepping up out of the dragon breath");
        bot.nav.reset();
        if (p.onGround()) {
            dodgeBase = bot.feet().getY();
            BlockPos up = bot.feet().above(2);
            if (solid(up)) { bot.act.breakBlock(up); return true; }
            bot.input.jump = true;
        } else if (dodgeBase != Integer.MIN_VALUE && p.getY() >= dodgeBase + 1.0) {
            bot.act.fastPlace = true;
            bot.act.placeBlock(new BlockPos(bot.feet().getX(), dodgeBase, bot.feet().getZ()));
            bot.act.fastPlace = false;
        }
        return true;
    }

    /** Ground to run on at this spot: something to stand on within one block down and room for the body. */
    private boolean safeRun(double x, double z) {
        BlockPos f = BlockPos.containing(x, bot.player().getY() + 0.2, z);
        if (solid(f) && solid(f.above())) return false;
        return solid(f.below()) || solid(f.below(2));
    }

    // ---- arrival ------------------------------------------------------------------------------

    private void arrive() {
        bot.setStatus("tunnelling in from the arrival platform");
        // Dragon fireballs put their cloud on anyone within a few blocks of the impact, even through
        // rock, so everything from here on happens well below the surface. Head for the thick middle
        // of the island first: out at the rim there is little rock between the bot and the void.
        if (goal == null) {
            goal = new Goal() {
                public boolean at(int x, int y, int z) { return x * x + z * z <= 46 * 46 && y <= 46 && y >= 24; }

                public double h(int x, int y, int z) {
                    double out = Math.max(0, Math.sqrt((double) x * x + (double) z * z) - 46);
                    return out * Goal.SPRINT + Math.max(0, y - 46) * 1.5 + Math.max(0, 24 - y) * 6;
                }

                public String toString() { return "island interior"; }
            };
        }
        Nav.Status st = bot.nav.goTo(goal);
        if (st == Nav.Status.DONE || stateTicks > 20 * 60 * 8) go(S.TOWERS);
        else if (st == Nav.Status.FAILED) goal = null;
    }

    /** Underground and not at full strength: sit tight, eat, and let the health come back. */
    private boolean recovering() {
        if (bot.player().getHealth() >= 18.5f) return false;
        if (!underCover()) {
            // At the bottom of an open shaft: put a lid on it first.
            BlockPos f = bot.feet();
            if (colSet && f.getX() == colX && f.getZ() == colZ && f.getY() < surfaceAt(colX, colZ) - 2) {
                bot.setStatus("closing the shaft to rest");
                bot.act.placeBlock(f.above(2));
                return true;
            }
            return false;
        }
        bot.setStatus("resting underground until healed");
        bot.reflex.sheltered = true;
        bot.reflex.topUp = true;
        bot.heartbeat = bot.tick;
        bot.nav.reset();
        return true;
    }

    // ---- shafts -------------------------------------------------------------------------------

    /** Feet level of the ground at a column (first open block above the terrain), or -1 if unknown. */
    private int surfaceAt(int x, int z) {
        if (!bot.level().getChunkSource().hasChunk(x >> 4, z >> 4)) return -1;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = 75; y > 5; y--) {
            BlockState s = bs(m.set(x, y, z));
            if (!s.is(Blocks.END_STONE) && !s.is(Blocks.BEDROCK)) continue;
            // The bot's own pillars are end stone too; real ground has end stone beside it.
            int around = 0;
            for (Direction d : DIRS) if (bs(new BlockPos(x, y, z).relative(d)).is(Blocks.END_STONE)) around++;
            if (around >= 2) return y + 1;
        }
        return -1;
    }

    /** A spot in the given column, comfortably below the surface. */
    private Goal columnGoal(int x, int z, int maxY) {
        return new Goal() {
            public boolean at(int X, int Y, int Z) { return X == x && Z == z && Y <= maxY; }

            public double h(int X, int Y, int Z) { return Goal.metric(x - X, 0, z - Z) + Math.max(0, Y - maxY) * 1.5; }

            public String toString() { return "column " + x + "," + z + " below " + maxY; }
        };
    }

    /** Underground travel to the foot of the current shaft column. Returns true once there. */
    private boolean travelToColumn() {
        BlockPos f = bot.feet();
        if (f.getX() == colX && f.getZ() == colZ && bot.player().onGround()) return true;
        int surface = surfaceAt(colX, colZ);
        if (surface < 0) {
            // Too far to see the terrain yet: just head that way underground.
            if (goal == null) goal = Goal.xz(colX, colZ, 24);
            if (bot.nav.goTo(goal) != Nav.Status.RUNNING) goal = null;
            return false;
        }
        if (goal == null || !goal.toString().startsWith("column")) goal = columnGoal(colX, colZ, surface - 4);
        Nav.Status st = bot.nav.goTo(goal);
        if (st == Nav.Status.FAILED) { goal = null; failTarget(); }
        return false;
    }

    private boolean centre() {
        LocalPlayer p = bot.player();
        double cx = colX + 0.5, cz = colZ + 0.5;
        if (Math.abs(p.getX() - cx) < 0.2 && Math.abs(p.getZ() - cz) < 0.2) return true;
        if (p.onGround()) {
            bot.act.faceXZ(cx, cz);
            bot.input.forward = true;
            bot.input.sneak = true;
        }
        return false;
    }

    /** One tick of pillaring straight up the column. Returns true when the feet are at topY. */
    private boolean ascendTick() {
        LocalPlayer p = bot.player();
        BlockPos f = bot.feet();
        if (f.getX() != colX || f.getZ() != colZ) { step(T.TRAVEL); return false; }
        if (p.onGround()) baseY = f.getY();
        if (baseY == Integer.MIN_VALUE) return false;
        if (p.onGround() && baseY >= topY) return true;
        if (++shaftIdle > 20 * 60 * 6) { failTarget(); return false; }
        if (bot.inv.countThrowaway() < 4) {
            bot.say("Out of blocks; going back down for more.");
            tower = null;
            colSet = false;
            step(T.DESCEND);
            return false;
        }
        if (p.onGround() && inBreath()) {
            // Breath on this level: no time for building, just get one block higher.
            BlockPos up = new BlockPos(colX, baseY + 2, colZ);
            if (solid(up)) bot.act.breakBlock(up);
            else bot.input.jump = true;
            return false;
        }
        if (p.onGround()) {
            if (!centre()) return false;
            // A cage the dragon cannot knock the bot out of, but can see into: a ring of blocks at
            // foot level and a lid overhead, with the sides open at head height. (If it could not see
            // the bot it would never finish its attack run.) Build the next level's ring and lid
            // before opening the old lid and stepping up.
            for (int lvl = 0; lvl <= 1 && ringFails < 16; lvl++) {
                for (Direction d : DIRS) {
                    BlockPos c = new BlockPos(colX, baseY + lvl, colZ).relative(d);
                    if (!solid(c)) {
                        bot.act.fastPlace = true;
                        bot.act.placeBlock(c);
                        bot.act.fastPlace = false;
                        ringFails++;
                        return false;
                    }
                }
            }
            BlockPos lid = new BlockPos(colX, baseY + 3, colZ);
            if (!solid(lid) && lidFails < 12) {
                // Something quick to break again, since every step up goes through the previous lid.
                var keep = bot.inv.preferBlock;
                if (bot.inv.count(Items.COBBLESTONE) > 0) bot.inv.preferBlock = Items.COBBLESTONE;
                bot.act.fastPlace = true;
                bot.act.placeBlock(lid);
                bot.act.fastPlace = false;
                bot.inv.preferBlock = keep;
                lidFails++;
                return false;
            }
            BlockPos up = new BlockPos(colX, baseY + 2, colZ);
            if (solid(up)) {
                if (bs(up).getDestroySpeed(bot.level(), up) < 0 || bs(up).is(Blocks.OBSIDIAN)) { failTarget(); return false; }
                bot.act.breakBlock(up);
                return false;
            }
            lidFails = 0;
            ringFails = 0;
            bot.input.jump = true;
            return false;
        }
        if (p.getY() >= baseY + 1.0) {
            bot.act.fastPlace = true;
            bot.act.placeBlock(new BlockPos(colX, baseY, colZ));
            bot.act.fastPlace = false;
        }
        return false;
    }

    /** Dig back down the shaft into the rock. Returns true when deep enough. */
    private boolean descendTick(int toY) {
        LocalPlayer p = bot.player();
        BlockPos f = bot.feet();
        if (!p.onGround()) return false;
        if (f.getY() <= toY) return true;
        if (!centre()) return false;
        if (digStartY == Integer.MIN_VALUE) { digStartY = f.getY(); lidDone = false; lidTries = 0; }
        // Four blocks down, close the hole at the top. A fireball that lands on the lid is then too
        // far above to put its cloud on the bot; any nearer and it would.
        if (!lidDone && f.getY() <= digStartY - 4) {
            BlockPos lid = new BlockPos(f.getX(), digStartY - 1, f.getZ());
            if (solid(lid) || ++lidTries > 30) lidDone = true;
            else bot.act.placeBlock(lid);
            return false;
        }
        BlockPos below = f.below();
        int surface = surfaceAt(f.getX(), f.getZ());
        if (bs(below).getDestroySpeed(bot.level(), below) < 0 || bs(below).is(Blocks.OBSIDIAN)) return true;
        // Inside the island, never dig out through its underside. (Up in the shaft there is only the pillar.)
        if (f.getY() <= surface && (!solid(below.below()) || !solid(below.below(2)))) return true;
        bot.act.breakBlock(below);
        return false;
    }

    private void failTarget() {
        if (state == S.TOWERS && tower != null) {
            dirIdx = (dirIdx + 1) % 4;
            if (++tower.fails >= 4) {
                bot.say("Could not get at the crystal at " + tower.cx + ", " + tower.cz + "; leaving it.");
                towers.remove(tower);
                tower = null;
            }
            colSet = false;
        } else if (state == S.SIEGE) {
            siegeTry++;
            colSet = false;
        }
        step(state == S.TOWERS && bot.feet().getY() > surfaceAt(bot.feet().getX(), bot.feet().getZ()) + 3 ? T.LEAP : T.DESCEND);
    }

    // ---- crystals -----------------------------------------------------------------------------

    private EndCrystal crystalAt(BlockPos pos) {
        for (Entity e : bot.level().entitiesForRendering()) {
            if (e instanceof EndCrystal ec && ec.isAlive() && ec.blockPosition().distSqr(pos) < 9) return ec;
        }
        return null;
    }

    private void towers() {
        if (towers == null) {
            towers = new ArrayList<>();
            var server = bot.serverLevel();
            if (server != null) {
                for (var spike : net.minecraft.world.level.levelgen.feature.EndSpikeFeature.getSpikesForLevel(server)) {
                    if (bot.memory.endTowersDone.contains(BlockPos.asLong(spike.getCenterX(), 0, spike.getCenterZ()))) continue;
                    towers.add(new Tower(spike.getCenterX(), spike.getCenterZ(), spike.getRadius(), spike.getHeight()));
                }
            }
        }
        if (tstate == T.LEAP) { leapTick(); return; }
        if (tstate == T.DESCEND) {
            // Always get back down into the rock before doing anything else.
            bot.setStatus("getting back underground");
            if (bot.feet().getX() != colX || bot.feet().getZ() != colZ) { colX = bot.feet().getX(); colZ = bot.feet().getZ(); }
            int surface = surfaceAt(bot.feet().getX(), bot.feet().getZ());
            if (descendTick(Math.max(12, surface - 9)) || actTicks > 20 * 60 * 4) {
                BlockPos over = bot.feet().above(2);
                if (!solid(over) && bot.player().onGround() && actTicks < 20 * 60 * 5) { bot.act.placeBlock(over); return; }
                step(T.TRAVEL);
            }
            return;
        }
        if (tower == null) {
            safePoint = underCover();
            if (recovering()) return;
            // The shafts are built from end stone only: crystal blasts and the dragon go through anything softer.
            if (bot.inv.count(Items.END_STONE) < 250) {
                int target = 330;
                restock = new MineTask(bot, "end stone", s -> s.is(Blocks.END_STONE), s -> s.is(Items.END_STONE),
                        () -> bot.inv.count(Items.END_STONE) >= target, true);
                restock.scanRadius = 2;
                restock.maxY = Math.min(46, bot.feet().getY() + 1); // quarry deep down, out of sight
                // ...in the middle of the island, and never through its underside.
                restock.where = q -> q.getX() * q.getX() + q.getZ() * q.getZ() < 52 * 52 && solid(q.below()) && solid(q.below(2)) && solid(q.below(3));
                return;
            }
            double best = Double.MAX_VALUE;
            for (Tower t : towers) {
                double d = new BlockPos(t.cx, bot.feet().getY(), t.cz).distSqr(bot.feet());
                if (d < best) { best = d; tower = t; }
            }
            if (tower == null) {
                bot.say("The crystals are dealt with. Setting up beside the fountain for the dragon.");
                go(S.SIEGE);
                return;
            }
            bot.say("Going after the end crystal at " + tower.cx + ", " + tower.cz + " (" + towers.size() + " left)");
            // Come up on the side of the tower nearest to the bot.
            double dx = bot.player().getX() - tower.cx, dz = bot.player().getZ() - tower.cz;
            dirIdx = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? 0 : 2) : (dz > 0 ? 1 : 3);
            colSet = false;
            step(T.TRAVEL);
        }
        if (!colSet) {
            BlockPos col = new BlockPos(tower.cx, 0, tower.cz).relative(DIRS[dirIdx], tower.radius + 1);
            colX = col.getX();
            colZ = col.getZ();
            // Stop with the head just under the tower's rim: close enough to reach the crystal,
            // and the obsidian is between the bot and the blast.
            topY = tower.height - 3;
            colSet = true;
        }
        bot.setStatus("crystal at " + tower.cx + ", " + tower.cz + ": " + switch (tstate) {
            case TRAVEL -> "tunnelling to the tower";
            case ASCEND -> "pillaring up beside the tower";
            case ACT -> "breaking the crystal";
            case LEAP -> "jumping down";
            case DESCEND -> "getting back underground";
        });
        switch (tstate) {
            case TRAVEL -> {
                if (recovering()) return;
                if (travelToColumn()) step(T.ASCEND);
            }
            case ASCEND -> {
                if (bot.player().getHealth() <= 8) { bot.say("Too hurt to keep climbing; getting down to heal."); step(T.LEAP); return; }
                if (ascendTick()) step(T.ACT);
            }
            case ACT -> {
                EndCrystal c = crystalAt(tower.crystalPos());
                if (c == null) {
                    if (actTicks > 3) {
                        bot.say("Crystal at " + tower.cx + ", " + tower.cz + " destroyed (" + (towers.size() - 1) + " left).");
                        bot.memory.endTowersDone.add(BlockPos.asLong(tower.cx, 0, tower.cz));
                        towers.remove(tower);
                        tower = null;
                        colSet = false;
                        step(T.LEAP);
                    }
                    return;
                }
                double d = Math.sqrt(c.getBoundingBox().distanceToSqr(bot.player().getEyePosition()));
                if (d > CRYSTAL_REACH || actTicks > 200) { failTarget(); return; }
                if (actTicks % 5 == 0) bot.act.attack(c);
            }
            default -> { }
        }
    }

    /** Off the pillar, away from the tower; the water-bucket reflex takes care of the landing. */
    private void leapTick() {
        LocalPlayer p = bot.player();
        bot.setStatus("jumping down");
        int surface = surfaceAt(bot.feet().getX(), bot.feet().getZ());
        if ((p.onGround() || p.fallDistance < 1.0) && surface >= 0 && bot.feet().getY() <= surface + 2 || p.isInWater()) {
            colX = bot.feet().getX();
            colZ = bot.feet().getZ();
            step(T.DESCEND);
            return;
        }
        if (bot.inv.count(Items.WATER_BUCKET) == 0 && p.onGround()) {
            // No water to land in: take the slow way down instead.
            colX = bot.feet().getX();
            colZ = bot.feet().getZ();
            step(T.DESCEND);
            return;
        }
        if (p.onGround()) {
            // Breath shot at the bot earlier is still pooled around the foot of the pillar for up to
            // half a minute. Do not jump into it.
            if (actTicks < 20 * 50) {
                for (Entity e : bot.level().entitiesForRendering()) {
                    if (!(e instanceof AreaEffectCloud cloud) || cloud.getY() > p.getY() - 4) continue;
                    double dx = p.getX() - cloud.getX(), dz = p.getZ() - cloud.getZ(), r = cloud.getRadius() + 7;
                    if (dx * dx + dz * dz < r * r) {
                        bot.setStatus("waiting for the breath below to clear before jumping");
                        return;
                    }
                }
            }
            Direction d = DIRS[dirIdx];
            BlockPos gate = bot.feet().relative(d);
            if (solid(gate)) { bot.act.breakBlock(gate); return; }
            if (solid(gate.above())) { bot.act.breakBlock(gate.above()); return; }
            bot.act.faceXZ(p.getX() + d.getStepX() * 6, p.getZ() + d.getStepZ() * 6);
            bot.input.forward = true;
        }
    }

    // ---- the dragon ---------------------------------------------------------------------------

    private EnderDragon findDragon() {
        for (Entity e : bot.level().entitiesForRendering()) {
            if (e instanceof EnderDragon d && d.isAlive()) return d;
        }
        return null;
    }

    private Goal siegeGoal;
    private BlockPos siegeAt;

    private void siegeMove(BlockPos to, double r) {
        if (siegeGoal == null || siegeAt == null || siegeAt.distSqr(to) > 4) {
            siegeAt = to;
            siegeGoal = Goal.near(to, r);
        }
        if (bot.nav.goTo(siegeGoal) == Nav.Status.FAILED) siegeGoal = null;
    }

    private void siege() {
        // Any tower the bot had to give up on gets another go between perches? No: just fight.
        LocalPlayer p = bot.player();
        EnderDragon dragon = findDragon();
        int ground = surfaceAt(6, 0);
        BlockPos post = new BlockPos(6, ground < 0 ? bot.feet().getY() : ground, 0);
        bot.nav.endOpenCost = 0; // on foot from here on
        if (dragon == null) {
            bot.setStatus("waiting for the dragon");
            siegeMove(post, 2);
            return;
        }
        int phase = dragon.getEntityData().get(EnderDragon.DATA_PHASE);
        boolean sitting = phase == 3 || phase == 5 || phase == 6 || phase == 7;
        if (!sitting) {
            if (p.getHealth() < 12 && recovering()) return;
            bot.setStatus("waiting by the fountain for the dragon to land (" + (int) dragon.getHealth() + " hp)");
            siegeMove(post, 2);
            return;
        }
        Vec3 eye = p.getEyePosition();
        EnderDragonPart best = null;
        double bestD = REACH * REACH;
        for (EnderDragonPart part : dragon.getSubEntities()) {
            double d = part.getBoundingBox().distanceToSqr(eye);
            if (part == dragon.head) d -= 8; // the head takes full damage
            if (d < bestD) { bestD = d; best = part; }
        }
        bot.setStatus("fighting the perched dragon (" + (int) dragon.getHealth() + " hp)");
        if (best != null) {
            bot.inv.holdWeapon();
            if (bot.act.attackReady()) bot.act.attack(best);
        }
        // Stay a few blocks off its head: close enough to strike, not close enough to be bitten.
        double hd = Math.sqrt(dragon.head.getBoundingBox().distanceToSqr(eye));
        if (hd > 4.6 || best == null) {
            int gy = surfaceAt((int) Math.floor(dragon.head.getX()), (int) Math.floor(dragon.head.getZ()));
            siegeMove(BlockPos.containing(dragon.head.getX(), gy < 0 ? p.getY() : gy, dragon.head.getZ()), 3.8);
        } else bot.nav.reset();
    }

    // ---- exit ---------------------------------------------------------------------------------

    private void exit() {
        bot.setStatus("leaving through the exit portal");
        if (exitBlock == null || !bs(exitBlock).is(Blocks.END_PORTAL)) {
            exitBlock = null;
            if (ticks % 20 == 0) {
                List<BlockPos> portal = bot.scan.find(s -> s.is(Blocks.END_PORTAL), 6, 30);
                portal.removeIf(b -> Math.abs(b.getX()) > 4 || Math.abs(b.getZ()) > 4);
                if (!portal.isEmpty()) exitBlock = portal.get(0);
            }
            if (exitBlock == null) return;
            goal = null;
        }
        Vec3 c = Vec3.atBottomCenterOf(exitBlock);
        double dx = bot.player().getX() - c.x, dz = bot.player().getZ() - c.z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > 3.5 || bot.player().getY() < exitBlock.getY() - 1) {
            if (goal == null) goal = Goal.near(exitBlock.above(), 3.0);
            Nav.Status st = bot.nav.goTo(goal);
            if (st == Nav.Status.FAILED) goal = null;
            if (st == Nav.Status.RUNNING) return;
        }
        bot.nav.reset();
        bot.act.faceXZ(c.x, c.z);
        bot.input.forward = true;
        if (bot.player().onGround() && bot.player().horizontalCollision) bot.input.jump = true;
    }
}
