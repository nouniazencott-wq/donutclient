package com.example.donutclient.mixin;

import com.example.donutclient.module.ModuleManager;
import com.example.donutclient.modules.ZoomModule;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Scales the camera FOV for the Zoom module.
 *
 * This is the only place the client touches vanilla internals, and the one
 * spot most likely to need a tweak when Minecraft updates. In 26.2 the world
 * FOV is computed once per frame by the private Camera#calculateFov(float)
 * (it lived in GameRenderer#getFov before the 26.x camera refactor). Since
 * 26.x is unobfuscated, open Camera in your IDE (Ctrl/Cmd+click) and confirm
 * the name/signature if this fails to apply — Mixin will log "Critical
 * injection failure" at startup if so.
 *
 * Only the world FOV is scaled; calculateHudFov (the first-person hand) is
 * left alone so the held item doesn't balloon while zooming.
 *
 * MixinExtras (@ModifyReturnValue) ships with Fabric Loader, no extra dependency.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @ModifyReturnValue(method = "calculateFov", at = @At("RETURN"))
    private float donutclient$applyZoom(float original) {
        ZoomModule zoom = ModuleManager.get().getModule(ZoomModule.class);
        return original * zoom.fovMultiplier();
    }
}
