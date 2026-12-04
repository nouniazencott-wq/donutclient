package com.example.donutclient.schematic;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Holds the loaded schematic and where it sits in the world, and works out
 * what's built, what's missing and what's wrong.
 *
 * This is a guide only: it draws ghost blocks and reports progress. It never
 * places, breaks or interacts with blocks for you.
 *
 * Two scans run on the client tick:
 *  - a near scan (every tick, a box around the player) that drives the ghost
 *    preview and the "next block" hint;
 *  - a full scan (spread over several ticks) that counts progress and the
 *    materials still needed for the whole build.
 */
public final class SchematicManager {
    private static final SchematicManager INSTANCE = new SchematicManager();

    public static SchematicManager get() {
        return INSTANCE;
    }

    /** Blocks around the player that get a ghost preview. */
    public static final int RENDER_RADIUS = 20;
    /** Upper bound on boxes drawn per tick, to keep big builds smooth. */
    private static final int MAX_BOXES = 3000;
    /** Cells the full scan checks per tick. */
    private static final int FULL_SCAN_BUDGET = 40_000;

    // Colors (ARGB): missing = blue, wrong block = red, wrong rotation/state = yellow.
    private static final GizmoStyle MISSING = GizmoStyle.strokeAndFill(0xC03FA9F5, 1.0f, 0x283FA9F5);
    private static final GizmoStyle WRONG = GizmoStyle.strokeAndFill(0xE0FF4040, 1.5f, 0x40FF4040);
    private static final GizmoStyle WRONG_STATE = GizmoStyle.strokeAndFill(0xE0FFC832, 1.5f, 0x30FFC832);
    private static final GizmoStyle NEXT = GizmoStyle.strokeAndFill(0xFF40FF80, 3.0f, 0x5040FF80);
    private static final GizmoStyle BOUNDS = GizmoStyle.stroke(0x80FFFFFF, 1.0f);

    public enum Status { CORRECT, MISSING, WRONG_BLOCK, WRONG_STATE, EXTRA }

    private final Minecraft mc = Minecraft.getInstance();

    private Schematic schematic;
    private BlockPos origin = BlockPos.ZERO;
    private Rotation rotation = Rotation.NONE;
    /** Only show this local Y layer, or -1 for all layers. */
    private int layer = -1;

    // Near-scan results
    private BlockPos nextPos;
    private BlockState nextState;

    // Full-scan state (in progress) and last finished results
    private int scanCursor;
    private int scanCorrect, scanWrong;
    private Map<Item, Integer> scanNeeded = new HashMap<>();
    private Stats stats = Stats.EMPTY;

    private SchematicManager() {}

    // ---- placement --------------------------------------------------------------

    public void load(Schematic s, BlockPos at) {
        schematic = s;
        origin = at;
        rotation = Rotation.NONE;
        layer = -1;
        resetScan();
    }

    public void unload() {
        schematic = null;
        nextPos = null;
        nextState = null;
        resetScan();
    }

    public boolean isLoaded() { return schematic != null; }
    public Schematic schematic() { return schematic; }
    public BlockPos origin() { return origin; }
    public Rotation rotation() { return rotation; }
    public int layer() { return layer; }

    public void setOrigin(BlockPos pos) { origin = pos; resetScan(); }
    public void move(int dx, int dy, int dz) { setOrigin(origin.offset(dx, dy, dz)); }
    public void rotateClockwise() { rotation = rotation.getRotated(Rotation.CLOCKWISE_90); resetScan(); }
    public void setLayer(int y) { layer = y; }

    private void resetScan() {
        scanCursor = 0;
        scanCorrect = 0;
        scanWrong = 0;
        scanNeeded = new HashMap<>();
        stats = Stats.EMPTY;
    }

    // ---- coordinate transforms ----------------------------------------------------

    public BlockPos toWorld(int x, int y, int z) {
        return new BlockPos(x, y, z).rotate(rotation).offset(origin);
    }

    private BlockPos toLocal(BlockPos world) {
        return world.subtract(origin).rotate(inverse(rotation));
    }

    private static Rotation inverse(Rotation r) {
        return switch (r) {
            case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
            case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
            default -> r;
        };
    }

    /** The block the schematic expects at a local position, rotated to match the placement. */
    private BlockState expected(int index) {
        BlockState s = schematic.getByIndex(index);
        return s == null ? null : s.rotate(rotation);
    }

    public static Status compare(BlockState expected, BlockState actual) {
        boolean liquid = actual.getBlock() instanceof LiquidBlock; // water/lava source or flow, not waterlogged blocks
        boolean empty = actual.isAir() || (actual.canBeReplaced() && !liquid);
        if (expected == null) {
            return empty || liquid ? Status.CORRECT : Status.EXTRA;
        }
        if (actual == expected) return Status.CORRECT;
        if (actual.getBlock() == expected.getBlock()) return Status.WRONG_STATE;
        if (empty || liquid) return Status.MISSING;
        return Status.WRONG_BLOCK;
    }

    // ---- per tick -------------------------------------------------------------------

    /** Called every client tick while the Schematic module is on. */
    public void tick(boolean drawGhosts) {
        Level level = mc.level;
        if (schematic == null || level == null || mc.player == null) return;

        fullScanStep(level);
        nearScan(level, drawGhosts);
    }

    private void nearScan(Level level, boolean draw) {
        Schematic s = schematic;
        BlockPos local = toLocal(mc.player.blockPosition());
        int r = RENDER_RADIUS;

        int x0 = Math.max(0, local.getX() - r), x1 = Math.min(s.sizeX - 1, local.getX() + r);
        int y0 = Math.max(0, local.getY() - r), y1 = Math.min(s.sizeY - 1, local.getY() + r);
        int z0 = Math.max(0, local.getZ() - r), z1 = Math.min(s.sizeZ - 1, local.getZ() + r);
        if (layer >= 0) { y0 = Math.max(y0, layer); y1 = Math.min(y1, layer); }

        BlockPos player = mc.player.blockPosition();
        BlockPos bestPos = null;
        BlockState bestState = null;
        double bestDist = Double.MAX_VALUE;
        int bestY = Integer.MAX_VALUE;

        try (var ignored = mc.collectPerTickGizmos()) {
            int boxes = 0;
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        BlockPos world = toWorld(x, y, z);
                        if (!level.isLoaded(world)) continue;
                        BlockState want = expected(s.index(x, y, z));
                        BlockState have = level.getBlockState(world);
                        Status status = compare(want, have);
                        if (status == Status.CORRECT) continue;

                        // Build bottom-up: prefer the lowest layer, then the closest block.
                        if (status == Status.MISSING) {
                            double d = world.distSqr(player);
                            if (y < bestY || (y == bestY && d < bestDist)) {
                                bestY = y;
                                bestDist = d;
                                bestPos = world;
                                bestState = want;
                            }
                        }

                        if (draw && boxes < MAX_BOXES) {
                            GizmoStyle style = switch (status) {
                                case MISSING -> MISSING;
                                case WRONG_STATE -> WRONG_STATE;
                                default -> WRONG;
                            };
                            Gizmos.cuboid(new AABB(world).deflate(0.02), style);
                            boxes++;
                        }
                    }
                }
            }

            if (draw) {
                if (bestPos != null) {
                    Gizmos.cuboid(new AABB(bestPos).deflate(-0.01), NEXT).setAlwaysOnTop();
                }
                BlockPos a = toWorld(0, 0, 0);
                BlockPos b = toWorld(s.sizeX - 1, s.sizeY - 1, s.sizeZ - 1);
                Gizmos.cuboid(AABB.encapsulatingFullBlocks(a, b), BOUNDS);
            }
        }

        nextPos = bestPos;
        nextState = bestState;
    }

    /** Checks a slice of the whole schematic each tick, then publishes totals. */
    private void fullScanStep(Level level) {
        Schematic s = schematic;
        int total = s.solidCount();
        int end = Math.min(total, scanCursor + FULL_SCAN_BUDGET);

        for (int i = scanCursor; i < end; i++) {
            int idx = s.solidIndex(i);
            BlockState want = expected(idx);
            BlockPos world = toWorld(s.xOf(idx), s.yOf(idx), s.zOf(idx));
            if (!level.isLoaded(world)) {
                addNeeded(want);
                continue;
            }
            Status status = compare(want, level.getBlockState(world));
            if (status == Status.CORRECT) {
                scanCorrect++;
            } else {
                if (status != Status.MISSING) scanWrong++;
                if (status != Status.WRONG_STATE) addNeeded(want);
            }
        }
        scanCursor = end;

        if (scanCursor >= total) {
            stats = new Stats(total, scanCorrect, scanWrong, materialList(scanNeeded));
            scanCursor = 0;
            scanCorrect = 0;
            scanWrong = 0;
            scanNeeded = new HashMap<>();
        }
    }

    /** How many of each item the remaining blocks need. Two-block things count once. */
    private void addNeeded(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return;
        if (state.hasProperty(BlockStateProperties.BED_PART)
                && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) return;

        Item item = state.getBlock().asItem();
        if (item == Items.AIR) return; // fire, water, portals… nothing to place by hand

        int count = 1;
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE)
                && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE) count = 2;
        scanNeeded.merge(item, count, Integer::sum);
    }

    private List<Material> materialList(Map<Item, Integer> needed) {
        Map<Item, Integer> have = new HashMap<>();
        if (mc.player != null) {
            Inventory inv = mc.player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (!stack.isEmpty()) have.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        List<Material> out = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : needed.entrySet()) {
            out.add(new Material(e.getKey(), e.getValue(), have.getOrDefault(e.getKey(), 0)));
        }
        // Most-short first, so the HUD shows what you actually need to go get.
        out.sort((a, b) -> Integer.compare(b.missing(), a.missing()) != 0
                ? Integer.compare(b.missing(), a.missing())
                : Integer.compare(b.needed(), a.needed()));
        return out;
    }

    // ---- results ---------------------------------------------------------------------

    public Stats stats() { return stats; }
    public BlockPos nextPos() { return nextPos; }
    public BlockState nextState() { return nextState; }

    public record Material(Item item, int needed, int have) {
        public int missing() { return Math.max(0, needed - have); }

        public String name() { return new ItemStack(item).getHoverName().getString(); }
    }

    public record Stats(int total, int correct, int wrong, List<Material> materials) {
        static final Stats EMPTY = new Stats(0, 0, 0, List.of());

        public boolean ready() { return total > 0; }

        public int percent() {
            return total == 0 ? 0 : (int) Math.floor(correct * 100.0 / total);
        }
    }
}
