package com.example.donutclient.modules;

import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.schematic.SchematicManager;
import com.example.donutclient.schematic.SchematicManager.Material;
import com.example.donutclient.schematic.SchematicManager.Stats;
import net.minecraft.core.BlockPos;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Schematic build guide: ghost-block preview, next-block hint, progress and a
 * materials list. Load a schematic with /schem load <name>; press the key
 * (default B) to show or hide the overlay.
 *
 * It only shows you what to place. It does not place anything for you.
 */
public class SchematicModule extends Module {
    private static final int MAX_MATERIAL_LINES = 8;

    public SchematicModule() {
        super("Schematic", "Ghost preview, progress and materials for a loaded schematic.", Category.BUILD, GLFW.GLFW_KEY_B);
        setEnabled(true);
    }

    @Override
    public void onTick() {
        SchematicManager.get().tick(true);
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        SchematicManager sm = SchematicManager.get();
        if (!sm.isLoaded()) return;

        Stats stats = sm.stats();
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("§l" + sm.schematic().name, 0xFFFFFFFF));

        if (!stats.ready()) {
            lines.add(new Line("Scanning…", 0xFFAAAAAA));
        } else {
            int pct = stats.percent();
            int color = pct >= 100 ? 0xFF55FF55 : 0xFFFFFFFF;
            lines.add(new Line("Progress: " + pct + "%  (" + stats.correct() + "/" + stats.total() + ")", color));
            if (stats.wrong() > 0) {
                lines.add(new Line("Wrong blocks: " + stats.wrong(), 0xFFFF5555));
            }
        }
        if (sm.layer() >= 0) {
            lines.add(new Line("Layer: " + sm.layer() + " / " + (sm.schematic().sizeY - 1), 0xFFAAAAFF));
        }

        BlockPos next = sm.nextPos();
        if (next != null && sm.nextState() != null && mc.player != null) {
            double dist = Math.sqrt(next.distSqr(mc.player.blockPosition()));
            lines.add(new Line("Next: " + sm.nextState().getBlock().getName().getString(), 0xFF55FF88));
            lines.add(new Line(String.format("  at %d %d %d  (%.0fm)", next.getX(), next.getY(), next.getZ(), dist), 0xFFAAAAAA));
        }

        if (stats.ready() && !stats.materials().isEmpty()) {
            lines.add(new Line("Materials (have / need):", 0xFFFFFFFF));
            int shown = 0;
            for (Material m : stats.materials()) {
                if (shown++ >= MAX_MATERIAL_LINES) {
                    lines.add(new Line("  +" + (stats.materials().size() - MAX_MATERIAL_LINES) + " more — /schem materials", 0xFFAAAAAA));
                    break;
                }
                int c = m.missing() == 0 ? 0xFF55FF55 : 0xFFFF7777;
                lines.add(new Line("  " + m.name() + "  " + m.have() + " / " + m.needed(), c));
            }
        }

        // Panel in the top-right corner.
        int width = 0;
        for (Line l : lines) width = Math.max(width, ctx.textWidth(l.text));
        int lh = ctx.font.lineHeight + 1;
        int x = ctx.screenWidth - width - 6;
        // Drop below vanilla's effect icons, which also live in the top-right.
        int y = mc.player != null && !mc.player.getActiveEffects().isEmpty() ? 56 : 4;
        ctx.rect(x - 3, y - 3, x + width + 3, y + lines.size() * lh + 2, 0x90000000);
        for (Line l : lines) {
            ctx.text(l.text, x, y, l.color);
            y += lh;
        }
    }

    private record Line(String text, int color) {}
}
