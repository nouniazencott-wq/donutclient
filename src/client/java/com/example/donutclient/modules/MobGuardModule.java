package com.example.donutclient.modules;

import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.setting.NumSetting;
import com.example.donutclient.util.SmoothAim;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Fights back against hostile mobs (zombies, skeletons, spiders...) that get
 * within reach: eases the camera onto the nearest one and hits it whenever
 * the attack cooldown is ready. Never targets players or passive animals.
 */
public class MobGuardModule extends Module {
    private final NumSetting range = add(new NumSetting("Range", 3.0, 2.0, 4.5, 0.5));
    private final NumSetting turnSpeed = add(new NumSetting("Turn Speed", 6, 1, 10, 1));

    private final SmoothAim aim = new SmoothAim();

    public MobGuardModule() {
        super("Mob Guard", "Kills hostile mobs that come within reach.", Category.WORLD, -1);
    }

    /** True while this module is moving the camera; Auto Walk waits for it. */
    public boolean busy() {
        return isEnabled() && aim.active();
    }

    @Override
    protected void onEnable() {
        aim.reset();
    }

    @Override
    protected void onDisable() {
        aim.reset();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (mc.gui.screen() != null) {
            aim.release();
            return;
        }

        Vec3 eye = mc.player.getEyePosition();
        double best = range.get() * range.get();
        LivingEntity target = null;
        Vec3 targetPoint = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Enemy) || !(e instanceof LivingEntity mob) || !mob.isAlive()) continue;
            // Closest point of the mob's hitbox to the eye, kept a little inside the box.
            AABB bb = mob.getBoundingBox();
            Vec3 point = new Vec3(
                    Mth.clamp(eye.x, bb.minX + 0.1, bb.maxX - 0.1),
                    Mth.clamp(eye.y, bb.minY + 0.2, bb.maxY - 0.2),
                    Mth.clamp(eye.z, bb.minZ + 0.1, bb.maxZ - 0.1));
            double d = point.distanceToSqr(eye);
            if (d > best || !mc.player.hasLineOfSight(mob)) continue;
            best = d;
            target = mob;
            targetPoint = point;
        }

        if (target == null) {
            aim.release();
            return;
        }
        aim.aimAt(targetPoint);
        if (aim.error() < 12f && mc.player.getAttackStrengthScale(0f) >= 0.95f) {
            mc.gameMode.attack(mc.player, target);
            mc.player.swing(InteractionHand.MAIN_HAND);
        }
    }

    @Override
    public void onRenderWorld(float partialTick) {
        aim.frame((float) turnSpeed.get());
    }
}
