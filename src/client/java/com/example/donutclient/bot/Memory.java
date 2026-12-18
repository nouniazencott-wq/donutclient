package com.example.donutclient.bot;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** Things worth remembering across tasks (and across deaths). */
public final class Memory {
    /** Overworld-side nether portal we built or used. */
    public BlockPos overworldPortal;
    /** Nether-side portal position. */
    public BlockPos netherPortal;
    public BlockPos strongholdPortal;
    /** Already down at the stronghold's depth (no need to look for a way underground again). */
    public boolean strongholdDeep;
    /** Eye of ender sightings: {x, z, dirX, dirZ}. */
    public final List<double[]> eyeLines = new ArrayList<>();
    /** The end portal has been completed (no more eyes needed). */
    public boolean portalFilled;
    public int framesMissing = -1;
    public boolean dragonDead;
    /** Nearest ocean monument (guardians): paths keep out of it. */
    public BlockPos monument;
    /** End towers (packed x,z of the centre) whose crystal is already gone. */
    public final java.util.Set<Long> endTowersDone = new java.util.HashSet<>();
    /** Where the bot last died and dropped its things (null once dealt with). */
    public BlockPos deathPos;
    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> deathDim;
    public long deathTick;
    public int deathsNearby;
    /** True while walking back for dropped items; dying again then means: let them go. */
    public boolean recovering, diedRecovering;

    /** Places where the bot died; resource gathering steers clear of them. */
    public final List<BlockPos> dangerZones = new ArrayList<>();

    public boolean dangerous(BlockPos p) {
        for (BlockPos d : dangerZones) if (d.distSqr(p) < 40 * 40) return true;
        return false;
    }
}
