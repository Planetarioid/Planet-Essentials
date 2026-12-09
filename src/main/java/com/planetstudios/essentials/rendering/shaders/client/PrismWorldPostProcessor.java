package com.planetstudios.essentials.rendering.shaders.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.planetstudios.essentials.EssentialsRuntime;
import com.planetstudios.essentials.PlanetEssentials;
import com.planetstudios.essentials.rendering.shaders.PrismPostProcessGraph;
import net.minecraft.client.renderer.rendertype.OutputTarget;

import java.util.List;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicBoolean;

/** Optional fullscreen effects at END_MAIN, after the world and before HUD rendering. */
public final class PrismWorldPostProcessor {
    private static final PrismRenderTargetManager TARGETS = new PrismRenderTargetManager();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static GpuDevice ownerDevice;
    private static GpuSampler sceneSampler;
    private static PrismFullscreenQuad fullscreenQuad;
    private static long failedGeneration = -1;

    private PrismWorldPostProcessor() {}

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) return;
        PrismFrameStageRegistry.register(PrismFrameStage.END_MAIN, context -> render());
    }

    private static PrismPostProcessGraph activeGraph() {
        PrismPostProcessGraph shaderGraph = ShaderPackRuntime.worldPostProcessGraph();
        boolean fxaaEnabled = EssentialsRuntime.config().antiAliasingEnabled
                && ShaderPackRuntime.isProgramAvailable(PrismFxaaProgram.ID);
        if (shaderGraph == null && !fxaaEnabled) return null;

        PrismPostProcessGraph.Builder builder = PrismPostProcessGraph.builder()
                .externalInput(PrismPostProcessGraph.SCENE_COLOR);
        String lastOutput = PrismPostProcessGraph.SCENE_COLOR;
        if (shaderGraph != null) {
            for (PrismPostProcessGraph.Pass pass : shaderGraph.passes()) builder.pass(pass);
            lastOutput = shaderGraph.output();
        }
        if (fxaaEnabled) {
            String output = "planet:fxaa_output";
            builder.pass(new PrismPostProcessGraph.Pass(
                    "planet:fxaa_pass", PrismFxaaProgram.ID, List.of(lastOutput), output));
            lastOutput = output;
        }
        if (lastOutput.equals(PrismPostProcessGraph.SCENE_COLOR)) return null;
        return builder.output(lastOutput).build();
    }

    private static void render() {
        var graph = activeGraph();
        if (graph == null) return;
        long generation = ShaderPackRuntime.pipelineSnapshot().generation();
        if (failedGeneration == generation) return;

        try {
            RenderSystem.assertOnRenderThread();
            GpuDevice device = RenderSystem.tryGetDevice();
            RenderTarget main = OutputTarget.MAIN_TARGET.getRenderTarget();
            if (device == null || main == null || main.getColorTextureView() == null) return;
            ensureDeviceResources(device);

            if (!PrismPostProcessExecutor.execute(
                    graph, main, device, sceneSampler, fullscreenQuad, TARGETS)) {
                return;
            }
        } catch (RuntimeException failure) {
            failedGeneration = generation;
            PlanetEssentials.LOGGER.error(
                    "Prism disabled fullscreen post-processing for shader generation {} after a render error",
                    generation, failure);
        }
    }

    private static void ensureDeviceResources(GpuDevice device) {
        if (ownerDevice == device && sceneSampler != null && fullscreenQuad != null) return;
        if (ownerDevice != null && ownerDevice != device) TARGETS.clear();
        releaseDeviceResources();
        ownerDevice = device;
        sceneSampler = device.createSampler(
                AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                FilterMode.LINEAR, FilterMode.LINEAR, 1, OptionalDouble.empty());
        fullscreenQuad = PrismFullscreenQuad.create(device);
    }

    public static void shutdown() {
        if (RenderSystem.isOnRenderThread()) {
            releaseDeviceResources();
            TARGETS.clear();
        } else {
            RenderSystem.queueFencedTask(() -> {
                releaseDeviceResources();
                TARGETS.clear();
            });
        }
    }

    private static void releaseDeviceResources() {
        if (sceneSampler != null) {
            try { sceneSampler.close(); } catch (RuntimeException ignored) {}
            sceneSampler = null;
        }
        if (fullscreenQuad != null) {
            try { fullscreenQuad.close(); } catch (RuntimeException ignored) {}
            fullscreenQuad = null;
        }
        ownerDevice = null;
    }
}
