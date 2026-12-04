package com.example.donutclient.modules;

import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;

/** Active potion effects with level and time left, in the info column. */
public class PotionsModule extends Module {
    private static final String[] ROMAN = {"", " II", " III", " IV", " V", " VI", " VII", " VIII", " IX", " X"};

    public PotionsModule() {
        super("Potions", "Lists your active effects and their time left.", Category.HUD, -1);
        setEnabled(true);
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        if (mc.player == null) return;
        for (MobEffectInstance e : mc.player.getActiveEffects()) {
            MobEffect effect = e.getEffect().value();
            int amp = e.getAmplifier();
            String level = amp >= 0 && amp < ROMAN.length ? ROMAN[amp] : " " + (amp + 1);
            String time;
            if (e.isInfiniteDuration()) {
                time = "∞";
            } else {
                int secs = e.getDuration() / 20;
                time = String.format("%d:%02d", secs / 60, secs % 60);
            }
            int color = effect.isBeneficial() ? 0xFF8FD3FF : 0xFFFF7777;
            ctx.infoLine(effect.getDisplayName().getString() + level + "  " + time, color);
        }
    }
}
