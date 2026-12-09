package com.planetstudios.essentials.client.mixin;

import com.mojang.blaze3d.textures.GpuSampler;
import com.planetstudios.essentials.rendering.shaders.client.ShaderPackRuntime;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainRenderGroupBoundary;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainReplacementRuntime;
import com.planetstudios.essentials.rendering.space.SpaceRendererCaptureRuntime;
import com.planetstudios.essentials.rendering.space.SpaceRendererRenderGroupBridge;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps vanilla authoritative unless Prism or the explicit Space Renderer experiment is selected. */
@Mixin(ChunkSectionsToRender.class)
public abstract class ChunkSectionsToRenderMixin {
    @Unique
    private boolean planetEssentials$groupStateStarted;

    @Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true)
    private void planetEssentials$beginTerrainRenderGroup(
            ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo callback) {
        boolean prismEnabled = ShaderPackRuntime.isEnabled();
        if (!prismEnabled && !SpaceRendererCaptureRuntime.isCaptureEnabled()) return;
        planetEssentials$groupStateStarted = true;
        // A borrowed snapshot is valid only inside the exact native callback
        // that captured it. Clear stale state before either renderer path runs.
        SpaceRendererRenderGroupBridge.endGroup();
        if (!prismEnabled) {
            ChunkSectionsToRender input = (ChunkSectionsToRender) (Object) this;
            SpaceRendererRenderGroupBridge.preflight(input, group, sampler);
            if (SpaceRendererRenderGroupBridge.tryExperimentalReplacement(input, group, sampler)) {
                SpaceRendererRenderGroupBridge.endGroup();
                planetEssentials$groupStateStarted = false;
                callback.cancel();
            }
            return;
        }
        PrismTerrainRenderGroupBoundary.begin((ChunkSectionsToRender) (Object) this, group, sampler);
        if (PrismTerrainReplacementRuntime.tryReplace(PrismTerrainRenderGroupBoundary.current())) {
            PrismTerrainRenderGroupBoundary.end();
            planetEssentials$groupStateStarted = false;
            callback.cancel();
        }
    }

    @Inject(method = "renderGroup", at = @At("RETURN"))
    private void planetEssentials$endTerrainRenderGroup(
            ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo callback) {
        if (!planetEssentials$groupStateStarted) return;
        planetEssentials$groupStateStarted = false;
        PrismTerrainRenderGroupBoundary.end();
        SpaceRendererRenderGroupBridge.endGroup();
    }
}
