package com.example.donutclient.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Eases the camera onto a point instead of snapping to it, and eases it back
 * to where the player was looking once released.
 *
 * Call {@link #aimAt} / {@link #release} from the tick and {@link #frame}
 * every rendered frame, so the motion is smooth at any frame rate.
 */
public final class SmoothAim {
    private final Minecraft mc = Minecraft.getInstance();
    private Vec3 target;
    private boolean tookOver, restoring;
    private float homeYaw, homePitch;
    private long lastFrame;

    public void aimAt(Vec3 point) {
        LocalPlayer p = mc.player;
        if (p == null) return;
        if (!tookOver) {
            tookOver = true;
            homeYaw = p.getYRot();
            homePitch = p.getXRot();
        }
        restoring = false;
        target = point;
    }

    /** Nothing to look at any more: ease back to the original view. */
    public void release() {
        target = null;
        if (tookOver) restoring = true;
    }

    public void reset() {
        target = null;
        tookOver = restoring = false;
        lastFrame = 0;
    }

    /** True while the camera is being moved (towards a target or back home). */
    public boolean active() {
        return tookOver;
    }

    public boolean hasTarget() {
        return target != null;
    }

    /** Yaw the player had before the camera was taken over. */
    public float homeYaw() {
        return homeYaw;
    }

    /** Degrees between the crosshair and the target, or 180 without a target. */
    public float error() {
        LocalPlayer p = mc.player;
        if (p == null || target == null) return 180f;
        float[] want = angles(p, target);
        return Math.max(Math.abs(Mth.wrapDegrees(want[0] - p.getYRot())), Math.abs(want[1] - p.getXRot()));
    }

    private static float[] angles(LocalPlayer p, Vec3 point) {
        Vec3 d = point.subtract(p.getEyePosition());
        float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG);
        return new float[]{yaw, pitch};
    }

    /** @param speed 1 (slow, gentle) .. 10 (fast) */
    public void frame(float speed) {
        long now = System.nanoTime();
        float dt = lastFrame == 0 ? 0 : Math.min(0.1f, (now - lastFrame) / 1.0e9f);
        lastFrame = now;
        LocalPlayer p = mc.player;
        if (p == null || dt <= 0 || mc.gui.screen() != null) return;

        float wantYaw, wantPitch;
        if (target != null) {
            float[] a = angles(p, target);
            wantYaw = a[0];
            wantPitch = a[1];
        } else if (restoring) {
            wantYaw = homeYaw;
            wantPitch = homePitch;
        } else {
            return;
        }

        float dYaw = Mth.wrapDegrees(wantYaw - p.getYRot());
        float dPitch = wantPitch - p.getXRot();

        // Exponential ease-out with a speed cap: quicker when far off, gentle when close.
        float blend = 1f - (float) Math.exp(-dt * speed * 1.5f);
        float cap = speed * 25f * dt;
        p.setYRot(p.getYRot() + Mth.clamp(dYaw * blend, -cap, cap));
        p.setXRot(Mth.clamp(p.getXRot() + Mth.clamp(dPitch * blend, -cap, cap), -90f, 90f));

        if (restoring && Math.abs(dYaw) < 0.5f && Math.abs(dPitch) < 0.5f) {
            restoring = false;
            tookOver = false;
        }
    }
}
