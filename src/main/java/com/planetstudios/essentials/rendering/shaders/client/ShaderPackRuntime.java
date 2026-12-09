package com.planetstudios.essentials.rendering.shaders.client;

import com.planetstudios.essentials.EssentialsRuntime;
import com.planetstudios.essentials.PlanetEssentials;
import com.planetstudios.essentials.rendering.shaders.PrismPostProcessGraph;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVanillaPipelineCache;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainReplacementRuntime;
import com.planetstudios.essentials.rendering.shaders.ShaderBindingLayout;
import com.planetstudios.essentials.rendering.shaders.ShaderPackCatalog;
import com.planetstudios.essentials.rendering.shaders.ShaderPackLoader;
import com.planetstudios.essentials.rendering.shaders.ShaderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.server.packs.resources.ResourceManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/** Client-side Prism shader pack discovery and transactional GPU compilation lifecycle. */
public final class ShaderPackRuntime {
    private static final Logger LOGGER = PlanetEssentials.LOGGER;
    private static final ShaderPackCatalog CATALOG = new ShaderPackCatalog();
    private static final ShaderPipeline PIPELINE = new ShaderPipeline();
    private static final MinecraftShaderBackend BACKEND = new MinecraftShaderBackend();
    private volatile static ResourceManager lastResourceManager;
    private static volatile String compiledPackId = "";
    /** Fast-path publication flag; avoids allocating a pipeline snapshot from render/worker hooks. */
    private static volatile boolean compiledProgramsAvailable;
    private static volatile boolean fxaaProgramAvailable;
    private static volatile PrismPostProcessGraph compiledPostProcessGraph;

    private ShaderPackRuntime() {}

    public static void reload(ResourceManager resourceManager) {
        lastResourceManager = resourceManager;
        ShaderPackDiscovery.DiscoveryResult discovered = ShaderPackDiscovery.discover(resourceManager);
        var config = EssentialsRuntime.config();
        String selectedId = config.selectedShaderPack;
        List<ShaderPackLoader.LoadedPack> packs = discovered.packs();
        var snapshot = CATALOG.replace(packs, discovered.errors());

        ShaderPackLoader.LoadedPack selectedPack = packs.stream()
                .filter(pack -> pack.manifest().id().equals(selectedId))
                .findFirst().orElse(null);
        List<com.planetstudios.essentials.rendering.shaders.ShaderProgramSpec> programs =
                new ArrayList<>(selectedPack == null ? List.of() : selectedPack.programs());
        boolean packDefinesFxaa = programs.stream().anyMatch(program -> program.id().equals(PrismFxaaProgram.ID));
        if (!packDefinesFxaa) programs.add(PrismFxaaProgram.spec());
        PrismPostProcessGraph postProcessGraph = selectedPack == null
                ? null : selectedPack.manifest().resolvedWorldPostProcessGraph();

        if (!selectedId.isBlank() && selectedPack == null) {
            LOGGER.warn("Selected Prism shader pack '{}' was not found in active resources.", selectedId);
        }
        LOGGER.info("Prism discovered {} shader packs and selected {} programs (catalog generation {}).",
                snapshot.packs().size(), programs.size(), snapshot.generation());

        RenderSystem.queueFencedTask(() -> {
            boolean published = PIPELINE.reload(programs, BACKEND);
            if (published) {
                compiledPackId = selectedId;
                compiledPostProcessGraph = postProcessGraph;
                compiledProgramsAvailable = !programs.isEmpty();
                fxaaProgramAvailable = PIPELINE.program(PrismFxaaProgram.ID) != null;
                PrismTerrainVanillaPipelineCache.clear();
                LOGGER.info("Prism compiled and published {} shader programs for pack '{}' (generation {}).",
                        PIPELINE.snapshot().programCount(), compiledPackId, PIPELINE.snapshot().generation());
            } else {
                fxaaProgramAvailable = PIPELINE.program(PrismFxaaProgram.ID) != null;
                LOGGER.warn("Prism shader reload failed; the previous compiled generation remains cached: {}",
                        PIPELINE.snapshot().lastFailure());
            }
        });
    }

    public static synchronized void selectPack(String packId) {
        var config = EssentialsRuntime.config();
        config.selectedShaderPack = packId == null ? "" : packId;
        config.validate();
        EssentialsRuntime.save();
        ResourceManager manager = lastResourceManager;
        if (manager != null) reload(manager);
    }

    public static boolean isEnabled() {
        var config = EssentialsRuntime.config();
        return compiledProgramsAvailable && config.shadersEnabled
                && !config.selectedShaderPack.isBlank()
                && config.selectedShaderPack.equals(compiledPackId);
    }

    /** True when a program may be submitted in the current feature state. */
    public static boolean isProgramAvailable(String programId) {
        if (PrismFxaaProgram.ID.equals(programId)) {
            return compiledProgramsAvailable && fxaaProgramAvailable
                    && EssentialsRuntime.config().antiAliasingEnabled;
        }
        return isEnabled();
    }

    public static String selectedPackId() { return EssentialsRuntime.config().selectedShaderPack; }
    public static String compiledPackId() { return compiledPackId; }
    public static PrismPostProcessGraph worldPostProcessGraph() {
        return isEnabled() ? compiledPostProcessGraph : null;
    }

    /** Returns the selected pack's already-compiled Terrain V1 program, if it declares one. */
    public static MinecraftShaderBackend.MinecraftCompiledProgram terrainProgram(String programId) {
        RenderSystem.assertOnRenderThread();
        if (!isEnabled() || !MinecraftShaderBackend.TERRAIN_V1_PROGRAM_ID.equals(programId)) return null;
        var program = PIPELINE.program(programId);
        if (program instanceof MinecraftShaderBackend.MinecraftCompiledProgram minecraftProgram
                && minecraftProgram.supportsTerrainV1()) return minecraftProgram;
        return null;
    }

    public static ShaderBindingLayout programBindings(String programId) {
        if (!isProgramAvailable(programId)) return null;
        var program = PIPELINE.program(programId);
        if (program instanceof MinecraftShaderBackend.MinecraftCompiledProgram minecraftProgram) {
            return minecraftProgram.bindings();
        }
        return null;
    }

    public static RenderPipeline renderPipeline(String programId) {
        if (!isProgramAvailable(programId)) return null;
        var program = PIPELINE.program(programId);
        if (program instanceof MinecraftShaderBackend.MinecraftCompiledProgram minecraftProgram) {
            return minecraftProgram.pipeline();
        }
        return null;
    }

    public static ShaderPackCatalog.Snapshot catalogSnapshot() { return CATALOG.snapshot(); }
    public static ShaderPipeline.Snapshot pipelineSnapshot() { return PIPELINE.snapshot(); }

    public static void shutdown() {
        PrismTerrainReplacementRuntime.shutdown();
        CATALOG.clear();
        lastResourceManager = null;
        compiledPackId = "";
        compiledProgramsAvailable = false;
        fxaaProgramAvailable = false;
        compiledPostProcessGraph = null;
        if (RenderSystem.isOnRenderThread()) {
            PrismTerrainVanillaPipelineCache.clear();
            PIPELINE.close();
        } else {
            RenderSystem.queueFencedTask(() -> {
                PrismTerrainVanillaPipelineCache.clear();
                PIPELINE.close();
            });
        }
    }
}
