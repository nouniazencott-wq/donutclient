package com.example.donutclient.modules;

import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import com.example.donutclient.module.ModuleManager;
import com.example.donutclient.setting.BoolSetting;
import com.example.donutclient.setting.NumSetting;
import com.example.donutclient.util.Chat;
import com.example.donutclient.util.SmoothAim;

import static com.example.donutclient.util.Keys.press;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Holds the forward key for you and, optionally, mines whatever blocks the way.
 *
 * You keep full control of the mouse while walking. The camera is only moved
 * when a block has to be mined: it eases onto the block (per frame, so there
 * is no snapping), the attack key is held until the block is gone, and the
 * camera then eases back to where you were looking.
 */
public class AutoWalkModule extends Module {
    /** How far ahead (blocks) to look for obstacles, and from how far to start mining. */
    private static final double LOOK_AHEAD = 3.2;
    private static final double REACH = 4.0;
    /** Stop walking when the obstacle is this close, instead of bumping into it. */
    private static final double STOP_DISTANCE = 2.1;

    private final BoolSetting breakBlocks = add(new BoolSetting("Break Blocks", true));
    private final BoolSetting skipContainers = add(new BoolSetting("Skip Containers", true));
    private final NumSetting turnSpeed = add(new NumSetting("Turn Speed", 4, 1, 10, 1));

    private final SmoothAim aim = new SmoothAim();
    private final Set<BlockPos> obstacles = new LinkedHashSet<>();
    private boolean holdingAttack;
    private boolean warnedStuck;

    public AutoWalkModule() {
        super("Auto Walk", "Walks forward for you and mines blocks in the way.", Category.MOVEMENT, -1);
    }

    @Override
    protected void onEnable() {
        aim.reset();
    }

    @Override
    protected void onDisable() {
        press(mc.options.keyUp, false);
        releaseAttack();
        aim.reset();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null) return;
        if (mc.gui.screen() != null) {
            releaseAttack();
            return;
        }

        if (guard().busy()) {
            // Fighting a mob: stand still and leave the camera to the guard.
            releaseAttack();
            press(mc.options.keyUp, false);
            return;
        }

        boolean walk = true;
        Vec3 point = null;
        obstacles.clear();

        if (breakBlocks.get()) {
            // While mining, keep walking along the direction we had before the camera moved.
            float yaw = aim.active() ? aim.homeYaw() : mc.player.getYRot();
            double dx = -Mth.sin(yaw * Mth.DEG_TO_RAD);
            double dz = Mth.cos(yaw * Mth.DEG_TO_RAD);
            Vec3 feet = mc.player.position();
            Vec3 eye = mc.player.getEyePosition();
            int footY = Mth.floor(feet.y + 0.01);

            BlockPos target = null;
            double targetDist = 0;
            for (double d = 0.7; d <= LOOK_AHEAD && target == null; d += 0.7) {
                // Centre line plus both shoulders, so the tunnel is wide enough to fit through.
                for (double side : new double[]{0, -0.3, 0.3}) {
                    double x = feet.x + dx * d - dz * side;
                    double z = feet.z + dz * d + dx * side;
                    // Head level first: it can be mined looking straight ahead.
                    for (int dy = 1; dy >= 0; dy--) {
                        BlockPos pos = BlockPos.containing(x, footY + dy, z);
                        if (!blocksPath(pos)) continue;
                        obstacles.add(pos);
                        if (target == null) {
                            target = pos;
                            targetDist = d;
                        }
                    }
                }
            }

            if (target != null) {
                // Aim at the part of the block closest to eye level, so the camera barely tilts.
                double ay = Mth.clamp(eye.y, target.getY() + 0.15, target.getY() + 0.85);
                Vec3 centre = new Vec3(target.getX() + 0.5, ay, target.getZ() + 0.5);
                if (centre.distanceTo(eye) <= REACH) point = centre;
                if (targetDist <= STOP_DISTANCE) walk = false;
            }
        }

        if (point != null) aim.aimAt(point); else aim.release();

        // Mine only while the crosshair is actually on one of the blocks in the way.
        boolean mine = false;
        if (point != null && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            mine = obstacles.contains(hit.getBlockPos());
        }
        if (mine) {
            press(mc.options.keyAttack, true);
            holdingAttack = true;
        } else {
            releaseAttack();
        }

        press(mc.options.keyUp, walk);

        // Blocked by something we refuse to mine (a container, bedrock): say so once.
        boolean stuck = mc.player.horizontalCollision && point == null;
        if (stuck && !warnedStuck) Chat.info("Auto Walk is blocked by something it won't break - steer around it.");
        warnedStuck = stuck;
    }

    private boolean blocksPath(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (state.getCollisionShape(mc.level, pos).isEmpty()) return false;
        if (state.getDestroySpeed(mc.level, pos) < 0) return false; // bedrock and friends
        return !(skipContainers.get() && state.hasBlockEntity());
    }

    /** Camera easing runs every frame so the motion is smooth at any frame rate. */
    @Override
    public void onRenderWorld(float partialTick) {
        if (guard().busy()) return; // the mob fight owns the camera for now
        aim.frame((float) turnSpeed.get());
    }

    private static MobGuardModule guard() {
        return ModuleManager.get().getModule(MobGuardModule.class);
    }

    private void releaseAttack() {
        if (holdingAttack) {
            press(mc.options.keyAttack, false);
            holdingAttack = false;
        }
    }
}
