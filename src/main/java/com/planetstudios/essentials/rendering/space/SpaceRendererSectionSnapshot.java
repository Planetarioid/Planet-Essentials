package com.planetstudios.essentials.rendering.space;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;

import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable block-state, packed-light, and baked-quad tint snapshot for one section plus a one-block border.
 * It contains no live level/region references and is safe to hand to CPU workers.
 */
public final class SpaceRendererSectionSnapshot {
    public static final int BORDER = 1;
    public static final int EDGE = 16 + BORDER * 2;
    public static final int STATE_COUNT = EDGE * EDGE * EDGE;

    private final SpaceRendererSectionManager.SectionKey key;
    private final BlockState[] states;
    private final int[] packedLights;
    /** Per-cell flat pairs of tint index and resolved RGB color. Null means no registered tint color. */
    private final int[][] tintColors;
    /** Immutable fluid metadata captured while the compile region is valid; null for empty-fluid cells. */
    private final FluidSample[] fluidSamples;
    /** Resolved atlas sprite UVs and per-position tint, captured before worker-thread meshing. */
    private final FluidVisual[] fluidVisuals;

    private SpaceRendererSectionSnapshot(SpaceRendererSectionManager.SectionKey key,
            BlockState[] states, int[] packedLights, int[][] tintColors, FluidSample[] fluidSamples,
            FluidVisual[] fluidVisuals) {
        this.key = Objects.requireNonNull(key, "key");
        if (states == null || states.length != STATE_COUNT) {
            throw new IllegalArgumentException("Section snapshot must contain exactly " + STATE_COUNT + " states");
        }
        if (packedLights == null || packedLights.length != STATE_COUNT) {
            throw new IllegalArgumentException("Section snapshot must contain exactly " + STATE_COUNT + " light values");
        }
        if (fluidSamples == null || fluidSamples.length != STATE_COUNT) {
            throw new IllegalArgumentException("Section snapshot must contain exactly " + STATE_COUNT + " fluid entries");
        }
        if (fluidVisuals == null || fluidVisuals.length != STATE_COUNT) {
            throw new IllegalArgumentException("Section snapshot must contain exactly " + STATE_COUNT + " fluid visual entries");
        }
        if (tintColors == null || tintColors.length != STATE_COUNT) {
            throw new IllegalArgumentException("Section snapshot must contain exactly " + STATE_COUNT + " tint entries");
        }
        this.states = states.clone();
        this.packedLights = packedLights.clone();
        this.tintColors = new int[STATE_COUNT][];
        this.fluidSamples = fluidSamples.clone();
        this.fluidVisuals = fluidVisuals.clone();
        for (int i = 0; i < STATE_COUNT; i++) {
            Objects.requireNonNull(this.states[i], "block state");
            this.tintColors[i] = tintColors[i] == null ? null : tintColors[i].clone();
            if (this.tintColors[i] != null && (this.tintColors[i].length & 1) != 0) {
                throw new IllegalArgumentException("Tint data must contain index/color pairs");
            }
        }
    }

    /** Copies block states, vanilla light, and model tint colors while the compile region is valid. */
    public static SpaceRendererSectionSnapshot capture(SectionPos section, RenderSectionRegion region,
            String dimensionId) {
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(region, "region");
        var key = new SpaceRendererSectionManager.SectionKey(dimensionId,
                section.x(), section.y(), section.z());
        int minX = Math.multiplyExact(section.x(), 16);
        int minY = Math.multiplyExact(section.y(), 16);
        int minZ = Math.multiplyExact(section.z(), 16);
        BlockState[] states = new BlockState[STATE_COUNT];
        int[] lights = new int[STATE_COUNT];
        int[][] tints = new int[STATE_COUNT][];
        FluidSample[] fluids = new FluidSample[STATE_COUNT];
        FluidVisual[] fluidVisuals = new FluidVisual[STATE_COUNT];
        // Many cells share the same atlas sprites. Reuse immutable UV records
        // instead of allocating duplicate metadata for every fluid block.
        Map<TextureAtlasSprite, FluidSprite> fluidSpriteCache = new IdentityHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        var minecraft = Minecraft.getInstance();
        var blockRenderer = minecraft.getBlockRenderer();
        var blockColors = minecraft.getBlockColors();

        for (int y = -BORDER; y < 16 + BORDER; y++) {
            for (int z = -BORDER; z < 16 + BORDER; z++) {
                for (int x = -BORDER; x < 16 + BORDER; x++) {
                    pos.set(minX + x, minY + y, minZ + z);
                    int index = index(x, y, z);
                    BlockState state = region.getBlockState(pos);
                    states[index] = state;
                    int block = region.getBrightness(LightLayer.BLOCK, pos);
                    int sky = region.getBrightness(LightLayer.SKY, pos);
                    lights[index] = packLight(block, sky);

                    FluidState fluidState = state.getFluidState();
                    if (!fluidState.isEmpty()) {
                        Vec3 flow = fluidState.getFlow(region, pos);
                        fluids[index] = new FluidSample(
                                BuiltInRegistries.FLUID.getKey(fluidState.getType()).toString(),
                                fluidState.getHeight(region, pos), fluidState.getOwnHeight(),
                                (float) flow.x, (float) flow.y, (float) flow.z, fluidState.isSource());
                        FluidRenderHandler handler = FluidRenderHandlerRegistry.INSTANCE.get(fluidState.getType());
                        if (handler != null) {
                            TextureAtlasSprite[] sprites = handler.getFluidSprites(region, pos, fluidState);
                            if (sprites != null && sprites.length >= 2 && sprites[0] != null && sprites[1] != null) {
                                TextureAtlasSprite overlay = sprites.length >= 3 ? sprites[2] : null;
                                // Visual records contain only primitive UVs, identifiers, and resolved tint.
                                fluidVisuals[index] = new FluidVisual(
                                        fluidSpriteCache.computeIfAbsent(sprites[0], FluidSprite::from),
                                        fluidSpriteCache.computeIfAbsent(sprites[1], FluidSprite::from),
                                        overlay == null ? null : fluidSpriteCache.computeIfAbsent(overlay, FluidSprite::from),
                                        handler.getFluidColor(region, pos, fluidState));
                            }
                        }
                    }

                    if (x >= 0 && x < 16 && y >= 0 && y < 16 && z >= 0 && z < 16
                            && state.getRenderShape() == RenderShape.MODEL) {
                        List<BlockModelPart> parts = blockRenderer.getBlockModel(state).collectParts(
                                RandomSource.create(state.getSeed(pos)));
                        Map<Integer, Integer> resolved = new HashMap<>();
                        for (BlockModelPart part : parts) {
                            captureTints(part.getQuads(null), state, region, pos, blockColors, resolved);
                            for (Direction side : Direction.values()) {
                                captureTints(part.getQuads(side), state, region, pos, blockColors, resolved);
                            }
                        }
                        if (!resolved.isEmpty()) {
                            int[] pairs = new int[resolved.size() * 2];
                            int pair = 0;
                            for (var entry : resolved.entrySet()) {
                                pairs[pair++] = entry.getKey();
                                pairs[pair++] = entry.getValue();
                            }
                            tints[index] = pairs;
                        }
                    }
                }
            }
        }
        return new SpaceRendererSectionSnapshot(key, states, lights, tints, fluids, fluidVisuals);
    }

    private static void captureTints(List<BakedQuad> quads, BlockState state, RenderSectionRegion region,
            BlockPos pos, net.minecraft.client.color.block.BlockColors blockColors,
            Map<Integer, Integer> resolved) {
        for (BakedQuad quad : quads) {
            if (quad.tintIndex() < 0 || resolved.containsKey(quad.tintIndex())) continue;
            int color = blockColors.getColor(state, region, pos, quad.tintIndex());
            if (color != -1) resolved.put(quad.tintIndex(), color);
        }
    }

    /** Test/adapter factory. The supplied arrays are defensively copied. */
    public static SpaceRendererSectionSnapshot fromStates(
            SpaceRendererSectionManager.SectionKey key, BlockState[] states) {
        int[] lights = new int[STATE_COUNT];
        Arrays.fill(lights, 0x00F000F0);
        return new SpaceRendererSectionSnapshot(key, states, lights, new int[STATE_COUNT][], new FluidSample[STATE_COUNT], new FluidVisual[STATE_COUNT]);
    }

    /** Test/adapter factory with explicit packed block/sky light values. */
    public static SpaceRendererSectionSnapshot fromStates(
            SpaceRendererSectionManager.SectionKey key, BlockState[] states, int[] packedLights) {
        return new SpaceRendererSectionSnapshot(key, states, packedLights, new int[STATE_COUNT][], new FluidSample[STATE_COUNT], new FluidVisual[STATE_COUNT]);
    }

    /** Test/adapter factory with explicit packed light and per-cell tint index/color pairs. */
    public static SpaceRendererSectionSnapshot fromStates(
            SpaceRendererSectionManager.SectionKey key, BlockState[] states, int[] packedLights,
            int[][] tintColors) {
        return new SpaceRendererSectionSnapshot(key, states, packedLights, tintColors, new FluidSample[STATE_COUNT], new FluidVisual[STATE_COUNT]);
    }

    /** Test/adapter factory with explicit immutable fluid metadata for selected cells. */
    public static SpaceRendererSectionSnapshot fromStates(
            SpaceRendererSectionManager.SectionKey key, BlockState[] states, int[] packedLights,
            int[][] tintColors, FluidSample[] fluidSamples) {
        return new SpaceRendererSectionSnapshot(key, states, packedLights, tintColors, fluidSamples,
                new FluidVisual[STATE_COUNT]);
    }

    /** Test/adapter factory with explicit fluid visual metadata. */
    public static SpaceRendererSectionSnapshot fromStates(
            SpaceRendererSectionManager.SectionKey key, BlockState[] states, int[] packedLights,
            int[][] tintColors, FluidSample[] fluidSamples, FluidVisual[] fluidVisuals) {
        return new SpaceRendererSectionSnapshot(key, states, packedLights, tintColors, fluidSamples, fluidVisuals);
    }

    /** Fluid geometry inputs copied from the live region before asynchronous meshing begins. */
    public record FluidSample(String typeId, float height, float ownHeight,
            float flowX, float flowY, float flowZ, boolean source) {
        public FluidSample {
            Objects.requireNonNull(typeId, "typeId");
            if (typeId.isBlank()) throw new IllegalArgumentException("Fluid type id cannot be blank");
            if (!Float.isFinite(height) || !Float.isFinite(ownHeight)
                    || !Float.isFinite(flowX) || !Float.isFinite(flowY) || !Float.isFinite(flowZ)) {
                throw new IllegalArgumentException("Fluid sample values must be finite");
            }
        }
    }

    /** Atlas-space texture coordinates copied from a live sprite without retaining it. */
    public record FluidSprite(String atlasId, float u0, float v0, float u1, float v1) {
        public FluidSprite {
            Objects.requireNonNull(atlasId, "atlasId");
            if (atlasId.isBlank() || !Float.isFinite(u0) || !Float.isFinite(v0)
                    || !Float.isFinite(u1) || !Float.isFinite(v1)
                    || u0 > u1 || v0 > v1) {
                throw new IllegalArgumentException("Invalid fluid sprite metadata");
            }
        }
        static FluidSprite from(TextureAtlasSprite sprite) {
            return new FluidSprite(sprite.atlasLocation().toString(),
                    sprite.getU0(), sprite.getV0(), sprite.getU1(), sprite.getV1());
        }
    }

    /** Still, flowing, optional overlay sprite, and resolved RGB tint for one fluid cell. */
    public record FluidVisual(FluidSprite still, FluidSprite flowing, FluidSprite overlay, int tintColor) {
        public FluidVisual {
            Objects.requireNonNull(still, "still");
            Objects.requireNonNull(flowing, "flowing");
        }
    }

    private static int packLight(int block, int sky) {
        return (block << 4) | (sky << 20);
    }

    private static int index(int x, int y, int z) {
        if (x < -BORDER || x >= 16 + BORDER
                || y < -BORDER || y >= 16 + BORDER
                || z < -BORDER || z >= 16 + BORDER) {
            throw new IndexOutOfBoundsException("Snapshot coordinates must be within [-1, 16]");
        }
        return ((y + BORDER) * EDGE + (z + BORDER)) * EDGE + (x + BORDER);
    }

    public SpaceRendererSectionManager.SectionKey key() { return key; }
    public BlockState blockState(int localX, int localY, int localZ) {
        return states[index(localX, localY, localZ)];
    }
    public FluidState fluidState(int localX, int localY, int localZ) {
        return blockState(localX, localY, localZ).getFluidState();
    }
    public int packedLight(int localX, int localY, int localZ) {
        return packedLights[index(localX, localY, localZ)];
    }
    /** Returns -1 when the cell has no resolved color for this model tint index. */
    public int tintColor(int localX, int localY, int localZ, int tintIndex) {
        int[] pairs = tintColors[index(localX, localY, localZ)];
        if (pairs == null) return -1;
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i] == tintIndex) return pairs[i + 1];
        }
        return -1;
    }
    public FluidSample fluidSample(int localX, int localY, int localZ) {
        return fluidSamples[index(localX, localY, localZ)];
    }
    /** Returns null when no Fabric fluid render handler supplied visual metadata. */
    public FluidVisual fluidVisual(int localX, int localY, int localZ) {
        return fluidVisuals[index(localX, localY, localZ)];
    }
    private static long spriteBytes(FluidSprite sprite) {
        return 16L + (long) sprite.atlasId().length() * Character.BYTES;
    }
    public int stateCount() { return states.length; }
    public long estimatedBytes() {
        long bytes = (long) states.length * (Long.BYTES + Integer.BYTES);
        for (int[] tint : tintColors) {
            if (tint != null) bytes += (long) tint.length * Integer.BYTES;
        }
        for (FluidSample fluid : fluidSamples) {
            if (fluid != null) bytes += 48L + (long) fluid.typeId().length() * Character.BYTES;
        }
        Map<FluidSprite, Boolean> countedSprites = new IdentityHashMap<>();
        for (FluidVisual visual : fluidVisuals) {
            if (visual == null) continue;
            bytes += 32L;
            if (countedSprites.put(visual.still(), Boolean.TRUE) == null) {
                bytes += spriteBytes(visual.still());
            }
            if (countedSprites.put(visual.flowing(), Boolean.TRUE) == null) {
                bytes += spriteBytes(visual.flowing());
            }
            if (visual.overlay() != null
                    && countedSprites.put(visual.overlay(), Boolean.TRUE) == null) {
                bytes += spriteBytes(visual.overlay());
            }
        }
        return bytes;
    }
}
