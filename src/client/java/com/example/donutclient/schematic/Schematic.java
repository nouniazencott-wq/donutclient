package com.example.donutclient.schematic;

import net.minecraft.world.level.block.state.BlockState;

/**
 * An immutable 3D grid of block states, in the schematic's own local space
 * (0..sizeX-1, 0..sizeY-1, 0..sizeZ-1). Air is stored as null.
 *
 * Index order is (y * sizeZ + z) * sizeX + x, matching Sponge and Litematica.
 */
public final class Schematic {
    public final String name;
    public final int sizeX, sizeY, sizeZ;
    private final BlockState[] states;
    /** Indices of every non-air cell, so scans can skip empty space. */
    private final int[] solid;
    /** Palette entries we couldn't resolve (unknown/modded blocks), read as air. */
    public final int unknownBlocks;

    Schematic(String name, int sizeX, int sizeY, int sizeZ, BlockState[] states, int unknownBlocks) {
        this.name = name;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.states = states;
        this.unknownBlocks = unknownBlocks;

        int count = 0;
        for (BlockState s : states) if (s != null) count++;
        solid = new int[count];
        int j = 0;
        for (int i = 0; i < states.length; i++) if (states[i] != null) solid[j++] = i;
    }

    public int index(int x, int y, int z) {
        return (y * sizeZ + z) * sizeX + x;
    }

    /** Block at a local position, or null for air / out of bounds. */
    public BlockState get(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) return null;
        return states[index(x, y, z)];
    }

    public BlockState getByIndex(int index) {
        return states[index];
    }

    public int solidCount() {
        return solid.length;
    }

    public int solidIndex(int i) {
        return solid[i];
    }

    public int xOf(int index) { return index % sizeX; }
    public int zOf(int index) { return (index / sizeX) % sizeZ; }
    public int yOf(int index) { return index / (sizeX * sizeZ); }
}
