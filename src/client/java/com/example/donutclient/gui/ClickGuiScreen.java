package com.example.donutclient.gui;

import com.example.donutclient.config.ClientConfig;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.module.ModuleManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The client menu: one column per category, one button per module.
 * Click a button to turn that module on or off.
 *
 * Opened with the "Open Menu" key (Right Shift by default) or the
 * "Donut Client" button in the pause menu. Built from vanilla widgets only,
 * so mouse and touch input (Android launchers) work without custom handling.
 */
public class ClickGuiScreen extends Screen {
    private static final int BUTTON_W = 120;
    private static final int MIN_BUTTON_W = 70;
    private static final int BUTTON_H = 20;
    private static final int ROW_GAP = 4;
    private static final int COLUMN_GAP = 10;
    private static final int HEADER_H = 14;
    private static final int TITLE_H = 20;

    /** Screen to return to on close (the pause menu), or null to go back to the game. */
    private final Screen parent;

    public ClickGuiScreen(Screen parent) {
        super(Component.literal("Donut Client"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        ModuleManager manager = ModuleManager.get();

        List<Category> columns = new ArrayList<>();
        int maxRows = 0;
        for (Category c : Category.values()) {
            int n = manager.byCategory(c).size();
            if (n > 0) {
                columns.add(c);
                maxRows = Math.max(maxRows, n);
            }
        }

        // Shrink buttons on narrow screens (phones, high GUI scale).
        int cols = Math.max(1, columns.size());
        int buttonW = Math.min(BUTTON_W, (width - 20 - (cols - 1) * COLUMN_GAP) / cols);
        buttonW = Math.max(MIN_BUTTON_W, buttonW);

        int totalW = cols * buttonW + (cols - 1) * COLUMN_GAP;
        int totalH = TITLE_H + HEADER_H + maxRows * (BUTTON_H + ROW_GAP) + ROW_GAP + BUTTON_H;
        int left = (width - totalW) / 2;
        int top = Math.max(8, (height - totalH) / 2);

        addCenteredText(title.copy().withStyle(ChatFormatting.BOLD), width / 2, top);

        int y0 = top + TITLE_H;
        for (int i = 0; i < columns.size(); i++) {
            Category category = columns.get(i);
            int x = left + i * (buttonW + COLUMN_GAP);

            addCenteredText(Component.literal(category.displayName).withStyle(ChatFormatting.GRAY),
                    x + buttonW / 2, y0);

            int y = y0 + HEADER_H;
            for (Module module : manager.byCategory(category)) {
                addRenderableWidget(moduleButton(module, x, y, buttonW));
                y += BUTTON_H + ROW_GAP;
            }
        }

        int doneY = y0 + HEADER_H + maxRows * (BUTTON_H + ROW_GAP) + ROW_GAP;
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(width / 2 - 75, doneY, 150, BUTTON_H)
                .build());
    }

    private Button moduleButton(Module module, int x, int y, int w) {
        KeyMapping mapping = ModuleManager.get().getKeyMapping(module);
        Component keyName = mapping != null && !mapping.isUnbound()
                ? mapping.getTranslatedKeyMessage()
                : Component.literal("none");

        Button button = Button.builder(label(module, keyName), b -> {
                    module.toggle();
                    b.setMessage(label(module, keyName));
                })
                .bounds(x, y, w, BUTTON_H)
                .tooltip(Tooltip.create(Component.literal(module.getDescription() + "\nKey: ")
                        .append(keyName)))
                .build();

        // Hold-to-use modules (Zoom) switch themselves off as soon as their key
        // is released, so a toggle button would do nothing. Show the key instead.
        if (module.isHoldToUse()) button.active = false;
        return button;
    }

    private static Component label(Module module, Component keyName) {
        if (module.isHoldToUse()) {
            return Component.literal(module.getName() + ": hold ").append(keyName);
        }
        return Component.literal(module.getName() + ": ")
                .append(module.isEnabled()
                        ? Component.literal("ON").withStyle(ChatFormatting.GREEN)
                        : Component.literal("OFF").withStyle(ChatFormatting.RED));
    }

    private void addCenteredText(Component text, int centerX, int y) {
        int w = font.width(text);
        addRenderableWidget(new StringWidget(centerX - w / 2, y, w, font.lineHeight, text, font));
    }

    /** Pressing the menu key again closes the menu. */
    @Override
    public boolean keyPressed(KeyEvent event) {
        KeyMapping menuKey = ModuleManager.get().getMenuKey();
        if (menuKey != null && menuKey.matches(event)) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        ClientConfig.save(); // keep module state even if the game later crashes
    }

    /** Pause in singleplayer only when opened from the pause menu. */
    @Override
    public boolean isPauseScreen() {
        return parent != null;
    }
}
