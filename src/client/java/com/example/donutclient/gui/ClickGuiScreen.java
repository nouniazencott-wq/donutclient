package com.example.donutclient.gui;

import com.example.donutclient.config.ClientConfig;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.module.ModuleManager;
import com.example.donutclient.modules.ClickGuiModule;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The click menu: one panel per category.
 *  - Left click a module to turn it on/off.
 *  - Drag a panel by its title bar.
 *  - Hover a module to see what it does and its key.
 *
 * Panel positions are remembered until you close the game.
 */
public class ClickGuiScreen extends Screen {
    private static final int PANEL_W = 110;
    private static final int HEADER_H = 16;
    private static final int ROW_H = 14;

    private static final int ACCENT = 0xFFE86FB3;      // donut pink
    private static final int HEADER_BG = 0xF0201A24;
    private static final int ROW_BG = 0xD0121014;
    private static final int ROW_HOVER = 0xD02A2230;

    /** Remembered between openings. */
    private static final Map<Category, int[]> POSITIONS = new EnumMap<>(Category.class);

    private Category dragging;
    private double dragOffX, dragOffY;

    public ClickGuiScreen() {
        super(Component.literal("Donut Client"));
    }

    @Override
    protected void init() {
        int x = 10;
        for (Category c : Category.values()) {
            if (modules(c).isEmpty()) continue;
            POSITIONS.computeIfAbsent(c, k -> new int[]{0, 30});
            int[] p = POSITIONS.get(c);
            if (p[0] == 0) p[0] = x;
            x += PANEL_W + 8;
        }
    }

    private static List<Module> modules(Category c) {
        List<Module> out = new ArrayList<>();
        for (Module m : ModuleManager.get().byCategory(c)) {
            if (!(m instanceof ClickGuiModule)) out.add(m);
        }
        return out;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);

        g.centeredText(font, "§lDonut Client", width / 2, 10, ACCENT);

        Module hovered = null;
        for (Map.Entry<Category, int[]> e : POSITIONS.entrySet()) {
            List<Module> list = modules(e.getKey());
            if (list.isEmpty()) continue;
            int px = e.getValue()[0], py = e.getValue()[1];

            g.fill(px, py, px + PANEL_W, py + HEADER_H, HEADER_BG);
            g.fill(px, py + HEADER_H - 1, px + PANEL_W, py + HEADER_H, ACCENT);
            g.text(font, e.getKey().displayName, px + 5, py + 4, 0xFFFFFFFF);

            int y = py + HEADER_H;
            for (Module m : list) {
                boolean hover = mouseX >= px && mouseX < px + PANEL_W && mouseY >= y && mouseY < y + ROW_H;
                if (hover) hovered = m;
                g.fill(px, y, px + PANEL_W, y + ROW_H, hover ? ROW_HOVER : ROW_BG);
                if (m.isEnabled()) g.fill(px, y, px + 2, y + ROW_H, ACCENT);
                g.text(font, m.getName(), px + 6, y + 3, m.isEnabled() ? ACCENT : 0xFFB0B0B0);
                y += ROW_H;
            }
        }

        // Tooltip bar at the bottom.
        if (hovered != null) {
            String key = ModuleManager.get().keyName(hovered);
            String tip = hovered.getDescription() + (key.isEmpty() ? "" : "   [" + key + "]");
            int w = font.width(tip);
            int tx = (width - w) / 2, ty = height - 20;
            g.fill(tx - 4, ty - 4, tx + w + 4, ty + font.lineHeight + 3, 0xE0000000);
            g.text(font, tip, tx, ty, 0xFFFFFFFF);
        } else {
            g.centeredText(font, "Click to toggle • drag titles to move • Esc to close", width / 2, height - 16, 0xFF808080);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        for (Map.Entry<Category, int[]> e : POSITIONS.entrySet()) {
            List<Module> list = modules(e.getKey());
            if (list.isEmpty()) continue;
            int px = e.getValue()[0], py = e.getValue()[1];
            if (mx < px || mx >= px + PANEL_W) continue;

            if (my >= py && my < py + HEADER_H) {
                dragging = e.getKey();
                dragOffX = mx - px;
                dragOffY = my - py;
                return true;
            }
            int idx = (int) ((my - py - HEADER_H) / ROW_H);
            if (my >= py + HEADER_H && idx < list.size() && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                list.get(idx).toggle();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging != null) {
            int[] p = POSITIONS.get(dragging);
            p[0] = (int) Math.max(0, Math.min(width - PANEL_W, event.x() - dragOffX));
            p[1] = (int) Math.max(0, Math.min(height - HEADER_H, event.y() - dragOffY));
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = null;
        return super.mouseReleased(event);
    }

    @Override
    public void removed() {
        ClientConfig.save();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
