package com.example.donutclient.modules;

import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * Armor and held item in the bottom-right corner, with durability left.
 * Durability turns red under 20%, so you know when to repair.
 */
public class ArmorModule extends Module {
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND
    };

    public ArmorModule() {
        super("Armor", "Shows your armor and held item with durability.", Category.HUD, -1);
        setEnabled(true);
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        if (mc.player == null) return;
        int y = ctx.screenHeight - 22;
        for (int i = SLOTS.length - 1; i >= 0; i--) {
            ItemStack stack = mc.player.getItemBySlot(SLOTS[i]);
            if (stack.isEmpty()) continue;
            int x = ctx.screenWidth - 20;

            if (stack.isDamageableItem()) {
                int left = stack.getMaxDamage() - stack.getDamageValue();
                float frac = left / (float) stack.getMaxDamage();
                int color = frac < 0.2f ? 0xFFFF5555 : frac < 0.5f ? 0xFFFFFF55 : 0xFF55FF55;
                String s = String.valueOf(left);
                ctx.text(s, x - ctx.textWidth(s) - 3, y + 5, color);
            }
            ctx.item(stack, x, y);
            y -= 18;
        }
    }
}
