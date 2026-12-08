package com.example.donutclient.modules;

import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.setting.NumSetting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static com.example.donutclient.util.Keys.press;

/**
 * Eats from the hotbar when hunger gets low, then switches back to the item
 * you were holding. Hunger is counted in points: 2 points = 1 drumstick, so
 * the default of 6 means "3 drumsticks left".
 */
public class AutoEatModule extends Module {
    private static final int FULL_ENOUGH = 18;

    private final NumSetting eatAt = add(new NumSetting("Hunger Points", 6, 2, 18, 1));

    private boolean eating;
    private int previousSlot;

    public AutoEatModule() {
        super("Auto Eat", "Eats hotbar food when hunger is low (6 points = 3 drumsticks).", Category.WORLD, -1);
    }

    @Override
    protected void onDisable() {
        stop();
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        Inventory inv = mc.player.getInventory();
        int food = mc.player.getFoodData().getFoodLevel();

        if (!eating) {
            if (food > eatAt.getInt() || mc.gui.screen() != null) return;
            int slot = findFood(inv);
            if (slot < 0) return;
            previousSlot = inv.getSelectedSlot();
            inv.setSelectedSlot(slot);
            eating = true;
        }

        boolean stillFood = isGoodFood(inv.getItem(inv.getSelectedSlot()));
        if (food >= FULL_ENOUGH || !stillFood || mc.gui.screen() != null) {
            stop();
        } else {
            press(mc.options.keyUse, true);
        }
    }

    private void stop() {
        if (!eating) return;
        eating = false;
        press(mc.options.keyUse, false);
        if (mc.player != null) mc.player.getInventory().setSelectedSlot(previousSlot);
    }

    private static int findFood(Inventory inv) {
        for (int i = 0; i < Inventory.getSelectionSize(); i++) {
            if (isGoodFood(inv.getItem(i))) return i;
        }
        return -1;
    }

    /** Food that is safe to eat and not too valuable to burn on hunger. */
    private static boolean isGoodFood(ItemStack stack) {
        if (stack.isEmpty() || !stack.has(DataComponents.FOOD)) return false;
        return !(stack.is(Items.ROTTEN_FLESH) || stack.is(Items.SPIDER_EYE) || stack.is(Items.POISONOUS_POTATO)
                || stack.is(Items.PUFFERFISH) || stack.is(Items.CHORUS_FRUIT) || stack.is(Items.SUSPICIOUS_STEW)
                || stack.is(Items.CHICKEN) || stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE));
    }
}
