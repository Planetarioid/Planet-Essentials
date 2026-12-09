package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.resources.Identifier;

import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cached Space Renderer shader variants that preserve each captured vanilla
 * terrain layer's fixed-function state. Shader sources, samplers, uniforms,
 * and vertex format remain Space Renderer-owned.
 */
public final class SpaceRendererVanillaPipelineCache {
    private static final AtomicLong IDS = new AtomicLong();
    private static final Map<ChunkSectionLayer, IdentityHashMap<RenderPipeline, RenderPipeline>> CACHE =
            new EnumMap<>(ChunkSectionLayer.class);

    private SpaceRendererVanillaPipelineCache() {}

    /** Resolves a cached custom-shader pipeline for the captured vanilla layer. */
    public static RenderPipeline resolve(ChunkSectionLayer layer,
            SpaceRendererVanillaPassSnapshot.LayerPipelineInput vanillaLayer) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(vanillaLayer, "vanillaLayer");
        if (!vanillaLayer.pipelineApplied() || vanillaLayer.state().isEmpty()) {
            throw new IllegalArgumentException("Cannot build a Space Renderer variant for an unapplied vanilla layer");
        }
        synchronized (CACHE) {
            IdentityHashMap<RenderPipeline, RenderPipeline> byVanilla = CACHE.get(layer);
            RenderPipeline cached = byVanilla == null ? null : byVanilla.get(vanillaLayer.pipeline());
            if (cached == null) {
                throw new IllegalStateException(
                        "Space Renderer has no startup-registered variant for vanilla layer " + layer);
            }
            return cached;
        }
    }

    /**
     * Registers all standard native-layer variants during client initialization,
     * before Minecraft compiles the renderer's pipeline set. Runtime preflight
     * only performs identity lookups and never creates late GPU pipelines.
     */
    public static void initialize() {
        synchronized (CACHE) {
            for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                RenderPipeline vanilla = layer.pipeline();
                IdentityHashMap<RenderPipeline, RenderPipeline> byVanilla =
                        CACHE.computeIfAbsent(layer, ignored -> new IdentityHashMap<>());
                if (byVanilla.containsKey(vanilla)) continue;
                RenderPipeline shader = SpaceRendererDrawExecutor.pipelineForLayer(layer);
                SpaceRendererVanillaPassSnapshot.PipelineState state =
                        SpaceRendererVanillaPassSnapshot.PipelineState.capture(vanilla);
                byVanilla.put(vanilla, buildForVanillaState(shader, vanilla, state));
            }
        }
    }

    static int cachedVariantCount() {
        synchronized (CACHE) {
            return CACHE.values().stream().mapToInt(Map::size).sum();
        }
    }

    static RenderPipeline buildForVanillaState(RenderPipeline spaceRendererShader,
            RenderPipeline vanillaPipeline,
            SpaceRendererVanillaPassSnapshot.PipelineState state) {
        Objects.requireNonNull(spaceRendererShader, "spaceRendererShader");
        Objects.requireNonNull(vanillaPipeline, "vanillaPipeline");
        Objects.requireNonNull(state, "state");
        long id = IDS.incrementAndGet();
        if (id <= 0) throw new IllegalStateException("Space Renderer pipeline identity exhausted");
        Identifier location = Identifier.fromNamespaceAndPath(
                "planet_essentials", "pipeline/space_terrain_vanilla_state/" + id);

        // Vanilla's shader defines carry the exact alpha-cutout threshold for
        // the selected layer. The custom shader consumes ALPHA_CUTOUT when set.
        ShaderDefines vanillaDefines = vanillaPipeline.getShaderDefines();
        RenderPipeline.Snippet shaderSnippet = new RenderPipeline.Snippet(
                Optional.of(spaceRendererShader.getVertexShader()),
                Optional.of(spaceRendererShader.getFragmentShader()),
                Optional.of(vanillaDefines),
                Optional.of(spaceRendererShader.getSamplers()),
                Optional.of(spaceRendererShader.getUniforms()),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty());

        RenderPipeline.Builder builder = RenderPipeline.builder(shaderSnippet)
                .withLocation(location)
                .withDepthTestFunction(state.depthTest())
                .withPolygonMode(state.polygonMode())
                .withCull(state.cull())
                .withColorWrite(state.writeColor(), state.writeAlpha())
                .withDepthWrite(state.writeDepth())
                .withColorLogic(state.colorLogic())
                .withDepthBias(state.depthBiasScale(), state.depthBiasConstant())
                .withVertexFormat(spaceRendererShader.getVertexFormat(),
                        spaceRendererShader.getVertexFormatMode());

        if (state.blend().isPresent()) builder.withBlend(state.blend().orElseThrow());
        else builder.withoutBlend();
        return RenderPipelines.register(builder.build());
    }

    /** Clears only the Java-side lookup; registered pipeline definitions remain owned by Minecraft. */
    public static void clear() {
        RenderSystem.assertOnRenderThread();
        synchronized (CACHE) {
            CACHE.clear();
        }
    }
}
