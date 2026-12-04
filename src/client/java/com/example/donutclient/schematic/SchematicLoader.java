package com.example.donutclient.schematic;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Reads the three common schematic formats into a {@link Schematic}:
 *
 *  .litematic   Litematica (all regions merged into one bounding box)
 *  .schem       Sponge Schematic v2 and v3 (WorldEdit / FAWE)
 *  .nbt         Vanilla structure block files
 *
 * Block states are parsed against the current game's block registry. Blocks
 * that don't exist in this version are read as air and counted in
 * {@link Schematic#unknownBlocks}. Old schematics are not run through
 * DataFixerUpper, so very old files (pre-1.13 names) won't resolve.
 */
public final class SchematicLoader {
    private SchematicLoader() {}

    public static Schematic load(Path file) throws IOException {
        String fileName = file.getFileName().toString();
        String lower = fileName.toLowerCase();
        String name = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;

        CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());

        if (lower.endsWith(".litematic")) return readLitematic(name, root);
        if (lower.endsWith(".schem") || lower.endsWith(".schematic")) return readSponge(name, root);
        if (lower.endsWith(".nbt")) return readStructure(name, root);
        throw new IOException("Unsupported file type: " + fileName + " (use .litematic, .schem or .nbt)");
    }

    // ---- Sponge (.schem) ------------------------------------------------------

    private static Schematic readSponge(String name, CompoundTag root) throws IOException {
        // v3 wraps everything in a "Schematic" compound; v2 has it at the root.
        CompoundTag tag = root.getCompound("Schematic").orElse(root);

        int w = tag.getShortOr("Width", (short) 0) & 0xFFFF;
        int h = tag.getShortOr("Height", (short) 0) & 0xFFFF;
        int l = tag.getShortOr("Length", (short) 0) & 0xFFFF;
        if (w == 0 || h == 0 || l == 0) throw new IOException("Not a Sponge schematic (missing Width/Height/Length)");

        CompoundTag paletteTag;
        byte[] data;
        if (tag.contains("Blocks")) { // v3
            CompoundTag blocks = tag.getCompoundOrEmpty("Blocks");
            paletteTag = blocks.getCompoundOrEmpty("Palette");
            data = blocks.getByteArray("Data").orElseThrow(() -> new IOException("Missing Blocks.Data"));
        } else { // v2
            paletteTag = tag.getCompoundOrEmpty("Palette");
            data = tag.getByteArray("BlockData").orElseThrow(() -> new IOException("Missing BlockData"));
        }

        int maxId = 0;
        for (String key : paletteTag.keySet()) maxId = Math.max(maxId, paletteTag.getIntOr(key, 0));
        BlockState[] palette = new BlockState[maxId + 1];
        int unknown = 0;
        for (String key : paletteTag.keySet()) {
            BlockState state = parseStateString(key);
            if (state == null) unknown++;
            palette[paletteTag.getIntOr(key, 0)] = airToNull(state);
        }

        BlockState[] states = new BlockState[w * h * l];
        // Block data is a stream of unsigned varints, one per block, in index order.
        int pos = 0;
        for (int i = 0; i < states.length; i++) {
            int value = 0, shift = 0;
            byte b;
            do {
                if (pos >= data.length) throw new IOException("Block data ends early");
                b = data[pos++];
                value |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
            states[i] = value < palette.length ? palette[value] : null;
        }
        return new Schematic(name, w, h, l, states, unknown);
    }

    // ---- Litematica (.litematic) ----------------------------------------------

    private static Schematic readLitematic(String name, CompoundTag root) throws IOException {
        CompoundTag regions = root.getCompoundOrEmpty("Regions");
        if (regions.keySet().isEmpty()) throw new IOException("Litematic has no regions");

        // First pass: overall bounding box. Region sizes can be negative, meaning
        // the region extends in the negative direction from its Position.
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (String key : regions.keySet()) {
            CompoundTag r = regions.getCompoundOrEmpty(key);
            int[] min = regionMin(r), size = regionSize(r);
            minX = Math.min(minX, min[0]); maxX = Math.max(maxX, min[0] + size[0] - 1);
            minY = Math.min(minY, min[1]); maxY = Math.max(maxY, min[1] + size[1] - 1);
            minZ = Math.min(minZ, min[2]); maxZ = Math.max(maxZ, min[2] + size[2] - 1);
        }
        int sx = maxX - minX + 1, sy = maxY - minY + 1, sz = maxZ - minZ + 1;
        BlockState[] states = new BlockState[sx * sy * sz];
        int unknown = 0;

        for (String key : regions.keySet()) {
            CompoundTag r = regions.getCompoundOrEmpty(key);
            int[] min = regionMin(r), size = regionSize(r);

            ListTag paletteList = r.getListOrEmpty("BlockStatePalette");
            BlockState[] palette = new BlockState[paletteList.size()];
            for (int i = 0; i < palette.length; i++) {
                CompoundTag entry = paletteList.getCompoundOrEmpty(i);
                BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, entry);
                if (state.isAir() && !entry.getStringOr("Name", "").endsWith("air")) unknown++;
                palette[i] = airToNull(state);
            }

            long[] packed = r.getLongArray("BlockStates").orElse(new long[0]);
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.length - 1)));
            long mask = (1L << bits) - 1;

            int ox = min[0] - minX, oy = min[1] - minY, oz = min[2] - minZ;
            int volume = size[0] * size[1] * size[2];
            for (int i = 0; i < volume; i++) {
                int id = (int) readPacked(packed, i, bits, mask);
                if (id >= palette.length || palette[id] == null) continue;
                int x = i % size[0];
                int z = (i / size[0]) % size[2];
                int y = i / (size[0] * size[2]);
                states[((y + oy) * sz + (z + oz)) * sx + (x + ox)] = palette[id];
            }
        }
        return new Schematic(name, sx, sy, sz, states, unknown);
    }

    private static int[] regionSize(CompoundTag r) {
        CompoundTag s = r.getCompoundOrEmpty("Size");
        return new int[]{
                Math.abs(s.getIntOr("x", 0)), Math.abs(s.getIntOr("y", 0)), Math.abs(s.getIntOr("z", 0))};
    }

    private static int[] regionMin(CompoundTag r) {
        CompoundTag p = r.getCompoundOrEmpty("Position");
        CompoundTag s = r.getCompoundOrEmpty("Size");
        int[] out = new int[3];
        String[] axes = {"x", "y", "z"};
        for (int a = 0; a < 3; a++) {
            int pos = p.getIntOr(axes[a], 0);
            int size = s.getIntOr(axes[a], 0);
            out[a] = size < 0 ? pos + size + 1 : pos;
        }
        return out;
    }

    /** Litematica's bit array: values are packed back to back and may span two longs. */
    private static long readPacked(long[] arr, int index, int bits, long mask) {
        long startOffset = (long) index * bits;
        int startIdx = (int) (startOffset >> 6);
        int endIdx = (int) (((long) (index + 1) * bits - 1) >> 6);
        int bitOffset = (int) (startOffset & 63);
        if (startIdx >= arr.length) return 0;
        if (startIdx == endIdx || endIdx >= arr.length) {
            return (arr[startIdx] >>> bitOffset) & mask;
        }
        return ((arr[startIdx] >>> bitOffset) | (arr[endIdx] << (64 - bitOffset))) & mask;
    }

    // ---- Vanilla structure (.nbt) ----------------------------------------------

    private static Schematic readStructure(String name, CompoundTag root) throws IOException {
        ListTag size = root.getListOrEmpty("size");
        if (size.size() != 3) throw new IOException("Not a structure file (missing size)");
        int sx = size.getIntOr(0, 0), sy = size.getIntOr(1, 0), sz = size.getIntOr(2, 0);

        ListTag paletteList = root.getListOrEmpty("palette");
        if (paletteList.isEmpty()) {
            // Files with random variants store several palettes; use the first.
            paletteList = root.getListOrEmpty("palettes").getListOrEmpty(0);
        }
        BlockState[] palette = new BlockState[paletteList.size()];
        int unknown = 0;
        for (int i = 0; i < palette.length; i++) {
            CompoundTag entry = paletteList.getCompoundOrEmpty(i);
            BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, entry);
            if (state.isAir() && !entry.getStringOr("Name", "").endsWith("air")) unknown++;
            palette[i] = airToNull(state);
        }

        BlockState[] states = new BlockState[sx * sy * sz];
        ListTag blocks = root.getListOrEmpty("blocks");
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag b = blocks.getCompoundOrEmpty(i);
            ListTag pos = b.getListOrEmpty("pos");
            int x = pos.getIntOr(0, -1), y = pos.getIntOr(1, -1), z = pos.getIntOr(2, -1);
            int id = b.getIntOr("state", -1);
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) continue;
            if (id < 0 || id >= palette.length) continue;
            states[(y * sz + z) * sx + x] = palette[id];
        }
        return new Schematic(name, sx, sy, sz, states, unknown);
    }

    // ---- helpers -----------------------------------------------------------------

    private static BlockState parseStateString(String s) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, s, false).blockState();
        } catch (CommandSyntaxException e) {
            return null;
        }
    }

    private static BlockState airToNull(BlockState state) {
        return state == null || state.isAir() ? null : state;
    }
}
