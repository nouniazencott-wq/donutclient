package com.example.donutclient.modules;

import com.example.donutclient.DonutClient;
import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.render.World;
import com.example.donutclient.setting.BoolSetting;
import com.example.donutclient.setting.NumSetting;
import com.example.donutclient.util.BlockEntities;
import com.example.donutclient.util.Chat;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Scans every loaded chunk for clusters of player-made block entities
 * (storage, hoppers, spawners, beacons...) and scores each chunk. Chunks over
 * the threshold are flagged, and flagged chunks that touch each other are
 * merged into one base: highlighted through walls, announced once in chat,
 * listed on the HUD and appended to config/donutclient-bases.csv. Logged
 * bases are loaded again the next time you join the same server.
 *
 * It only reads data the server already sent to the client, so it can't see
 * anything the server hides (anti-xray / block-entity obfuscation).
 */
public class BaseFinderModule extends Module {
    private static final int CHUNKS_PER_TICK = 24;
    private static final Path LOG = FabricLoader.getInstance().getConfigDir().resolve("donutclient-bases.csv");

    private final BoolSetting donutOnly = add(new BoolSetting("Donut SMP Only", true));
    private final NumSetting minScore = add(new NumSetting("Min Score", 12, 4, 100, 1));
    private final NumSetting maxY = add(new NumSetting("Max Y", 320, -64, 320, 8));
    private final BoolSetting skipStructures = add(new BoolSetting("Skip Structures", true));
    private final BoolSetting tracers = add(new BoolSetting("Tracers", true));
    private final BoolSetting chatAlert = add(new BoolSetting("Chat Alert", true));
    private final BoolSetting sound = add(new BoolSetting("Sound", true));
    private final BoolSetting hudList = add(new BoolSetting("HUD List", true));
    private final BoolSetting logFile = add(new BoolSetting("Log To File", true));

    /** One flagged chunk. */
    private record Find(String dim, int cx, int cz, int score, int storage, int spawners, AABB box) {}

    /** One or more touching flagged chunks. */
    public record Base(int score, int storage, int spawners, int chunks, AABB box) {
        public Vec3 center() {
            return box.getCenter();
        }
    }

    private final Map<String, Find> finds = new LinkedHashMap<>();
    private final Set<String> logged = new HashSet<>();
    private List<Base> bases = new ArrayList<>();
    private boolean dirty = true;

    private ClientLevel lastLevel;
    private String server = "";
    private String dim = "";
    private boolean active;
    private int cursor;

    public BaseFinderModule() {
        super("Base Finder", "Flags chunks packed with storage, spawners and other player-made blocks.",
                Category.WORLD, -1);
    }

    private static String key(String dim, int cx, int cz) {
        return dim + ":" + cx + ":" + cz;
    }

    @Override
    protected void onEnable() {
        cursor = 0;
        lastLevel = null; // forces the server / saved-bases check on the next tick
    }

    @Override
    public void onTick() {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        if (level != lastLevel) {
            lastLevel = level;
            dim = level.dimension().identifier().toString();
            cursor = 0;
            dirty = true;
            ServerData data = mc.getCurrentServer();
            String now = data == null ? "singleplayer" : data.ip.toLowerCase(Locale.ROOT);
            if (!now.equals(server)) {
                server = now;
                finds.clear();
                logged.clear();
                loadSaved();
            }
        }
        active = !donutOnly.get() || server.contains("donutsmp");
        if (!active) return;

        int r = mc.options.getEffectiveRenderDistance();
        int side = 2 * r + 1;
        int total = side * side;
        int pcx = mc.player.chunkPosition().x();
        int pcz = mc.player.chunkPosition().z();
        for (int i = 0; i < CHUNKS_PER_TICK; i++) {
            int idx = Math.floorMod(cursor++, total);
            int cx = pcx - r + idx % side;
            int cz = pcz - r + idx / side;
            LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk != null) scan(chunk, cx, cz);
        }
    }

    private void scan(LevelChunk chunk, int cx, int cz) {
        float score = 0;
        int storage = 0, spawners = 0;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxYy = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int limitY = maxY.getInt();
        boolean structure = false;

        for (BlockEntity be : chunk.getBlockEntities().values()) {
            BlockPos p = be.getBlockPos();
            if (p.getY() > limitY) continue;
            String n = BlockEntities.name(be);
            if (BlockEntities.isStructureMarker(n)) structure = true;
            float w = BlockEntities.baseWeight(n);
            if (w <= 0) continue;
            score += w;
            if (BlockEntities.isStorage(n)) storage++;
            if (BlockEntities.isSpawner(n)) spawners++;
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxYy = Math.max(maxYy, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }

        String key = key(dim, cx, cz);
        if (score < minScore.get() || (structure && skipStructures.get())) {
            if (finds.remove(key) != null) dirty = true;
            return;
        }
        AABB box = new AABB(minX, minY, minZ, maxX + 1, maxYy + 1, maxZ + 1).inflate(0.5);
        Find find = new Find(dim, cx, cz, Math.round(score), storage, spawners, box);
        boolean isNew = finds.put(key, find) == null;
        dirty = true;
        if (isNew) {
            // A chunk next to an already flagged one is the same base: no second alert.
            if (!hasFlaggedNeighbour(cx, cz)) announce(find);
            log(key, find);
        }
    }

    private boolean hasFlaggedNeighbour(int cx, int cz) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx != 0 || dz != 0) && finds.containsKey(key(dim, cx + dx, cz + dz))) return true;
            }
        }
        return false;
    }

    private void announce(Find f) {
        Vec3 c = f.box().getCenter();
        String where = String.format("%d %d %d", (int) c.x, (int) c.y, (int) c.z);
        if (chatAlert.get()) {
            Chat.infoCopy("Possible base at " + where + " - score " + f.score()
                    + " (" + f.storage() + " storage, " + f.spawners() + " spawners)", where);
        }
        if (sound.get()) Chat.ping();
    }

    // ---- persistence ---------------------------------------------------

    private void log(String key, Find f) {
        if (!logFile.get() || !logged.add(key)) return;
        Vec3 c = f.box().getCenter();
        String line = String.join(",",
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                server, f.dim(),
                Integer.toString((int) Math.floor(c.x)), Integer.toString((int) Math.floor(c.y)),
                Integer.toString((int) Math.floor(c.z)),
                Integer.toString(f.score()), Integer.toString(f.storage()), Integer.toString(f.spawners()));
        try {
            if (!Files.exists(LOG)) {
                Files.createDirectories(LOG.getParent());
                Files.writeString(LOG, "time,server,dimension,x,y,z,score,storage,spawners\n");
            }
            Files.writeString(LOG, line + "\n", StandardOpenOption.APPEND);
        } catch (IOException e) {
            DonutClient.LOGGER.error("Could not write base log", e);
        }
    }

    /** Bring back bases logged on this server in earlier sessions (no alerts). */
    private void loadSaved() {
        if (!Files.exists(LOG)) return;
        try {
            for (String line : Files.readAllLines(LOG)) {
                String[] p = line.split(",");
                if (p.length < 9 || !p[1].equals(server)) continue;
                try {
                    int x = Integer.parseInt(p[3]), y = Integer.parseInt(p[4]), z = Integer.parseInt(p[5]);
                    String k = key(p[2], x >> 4, z >> 4);
                    AABB box = new AABB(x - 2, y - 2, z - 2, x + 3, y + 3, z + 3);
                    finds.put(k, new Find(p[2], x >> 4, z >> 4, Integer.parseInt(p[6]),
                            Integer.parseInt(p[7]), Integer.parseInt(p[8]), box));
                    logged.add(k);
                } catch (NumberFormatException ignored) {
                    // header or damaged row
                }
            }
        } catch (IOException e) {
            DonutClient.LOGGER.error("Could not read base log", e);
        }
        dirty = true;
    }

    // ---- clustering ----------------------------------------------------

    /** Merge touching flagged chunks of the current dimension into bases. */
    private List<Base> bases() {
        if (!dirty) return bases;
        dirty = false;
        List<Base> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Map.Entry<String, Find> e : finds.entrySet()) {
            if (!e.getValue().dim().equals(dim) || !seen.add(e.getKey())) continue;
            int score = 0, storage = 0, spawners = 0, chunks = 0;
            AABB box = null;
            ArrayDeque<Find> queue = new ArrayDeque<>();
            queue.add(e.getValue());
            while (!queue.isEmpty()) {
                Find f = queue.poll();
                score += f.score();
                storage += f.storage();
                spawners += f.spawners();
                chunks++;
                box = box == null ? f.box() : box.minmax(f.box());
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        String k = key(dim, f.cx() + dx, f.cz() + dz);
                        Find n = finds.get(k);
                        if (n != null && seen.add(k)) queue.add(n);
                    }
                }
            }
            out.add(new Base(score, storage, spawners, chunks, box));
        }
        bases = out;
        return out;
    }

    private List<Base> nearest(Vec3 from) {
        List<Base> out = new ArrayList<>(bases());
        out.sort(Comparator.comparingDouble(b -> b.center().distanceToSqr(from)));
        return out;
    }

    private static int color(Base b) {
        return b.spawners() > 1 ? 0xFFFF3030 : 0xFFFFAA00;
    }

    // ---- drawing -------------------------------------------------------

    @Override
    public void onRenderWorld(float partialTick) {
        if (!active || mc.player == null) return;
        int shown = 0;
        for (Base b : nearest(World.cameraPos())) {
            int c = color(b);
            World.box(b.box(), c, 3f, World.alpha(c, 40));
            Vec3 center = b.center();
            World.text("Base  score " + b.score(), new Vec3(center.x, b.box().maxY + 1.5, center.z), c);
            if (tracers.get() && shown < 8) World.tracer(center, c, 2.5f);
            shown++;
        }
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        if (!hudList.get() || mc.player == null) return;
        int y = 44;
        if (!active) {
            ctx.label("Base Finder: off (not on Donut SMP)", 4, y, 0xFFAAAAAA);
            return;
        }
        Vec3 me = mc.player.position();
        List<Base> list = nearest(me);
        ctx.label("Base Finder: " + list.size() + " found", 4, y, 0xFFFFAA00);
        for (int i = 0; i < Math.min(5, list.size()); i++) {
            Base b = list.get(i);
            Vec3 c = b.center();
            y += ctx.font.lineHeight + 5;
            ctx.label(String.format("%d %d %d  score %d  %dm",
                    (int) c.x, (int) c.y, (int) c.z, b.score(), (int) Math.sqrt(c.distanceToSqr(me))),
                    4, y, color(b));
        }
    }
}
