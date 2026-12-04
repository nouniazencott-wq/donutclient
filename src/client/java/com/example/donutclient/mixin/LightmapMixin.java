package com.example.donutclient.mixin;

import com.example.donutclient.module.ModuleManager;
import com.example.donutclient.modules.FullbrightModule;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fullbright: after vanilla fills in the lightmap state each frame, apply the
 * night-vision brightening at full strength. Purely visual and client-side;
 * no effect is actually given to the player.
 */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class LightmapMixin {

    @Inject(method = "extract", at = @At("RETURN"))
    private void donutclient$fullbright(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        if (ModuleManager.get().getModule(FullbrightModule.class).isEnabled()) {
            state.nightVisionEffectIntensity = 1.0f;
        }
    }
}
