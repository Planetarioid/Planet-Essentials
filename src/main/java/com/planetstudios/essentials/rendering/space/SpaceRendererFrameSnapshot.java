package com.planetstudios.essentials.rendering.space;

import com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainGpuMesh;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainTranslucentSorter;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Immutable render-thread snapshot connecting the current vanilla visible draw
 * list to Space Renderer-owned GPU meshes. Incomplete snapshots are never
 * eligible for takeover; vanilla remains the authoritative fallback.
 */
public final class SpaceRendererFrameSnapshot {
    public static final int MAX_SORTED_INDEX_DRAWS_PER_FRAME = 4096;
    public static final long MAX_SORTED_INDEX_BYTES_PER_FRAME = 32L * 1024 * 1024;
    private final long sequence;
    private final List<Draw> draws;
    private final int requiredDraws;
    private final int missingMeshes;
    private final List<SortedTranslucentDraw> preparedTranslucentDraws;

    private SpaceRendererFrameSnapshot(long sequence, List<Draw> draws,
            int requiredDraws, int missingMeshes, List<SortedTranslucentDraw> preparedTranslucentDraws) {
        this.sequence = sequence;
        this.draws = List.copyOf(draws);
        this.requiredDraws = requiredDraws;
        this.missingMeshes = missingMeshes;
        this.preparedTranslucentDraws = List.copyOf(preparedTranslucentDraws);
    }

    public static SpaceRendererFrameSnapshot capture(long sequence,
            List<DrawInput> inputs,
            Function<DrawInput, PrismTerrainGpuMesh> meshLookup) {
        if (sequence <= 0) throw new IllegalArgumentException("Frame sequence must be positive");
        Objects.requireNonNull(inputs, "inputs");
        Objects.requireNonNull(meshLookup, "meshLookup");
        List<Draw> resolved = new ArrayList<>(inputs.size());
        Set<Object> identities = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int missing = 0;
        for (DrawInput input : inputs) {
            Objects.requireNonNull(input, "draw input");
            if (!identities.add(input.vanillaDraw())) {
                throw new IllegalArgumentException("A vanilla draw identity may appear only once per frame");
            }
            PrismTerrainGpuMesh mesh = meshLookup.apply(input);
            if (mesh == null || !mesh.isOpen() || mesh.vertexCount() <= 0 || mesh.vertexCount() % 4 != 0
                    || (requiresTranslucentSort(input.layerId()) && !mesh.hasQuadCenters())) {
                missing++;
                continue;
            }
            resolved.add(new Draw(input, mesh));
        }
        return new SpaceRendererFrameSnapshot(sequence, resolved, inputs.size(), missing, List.of());
    }

    public static SpaceRendererFrameSnapshot empty(long sequence) {
        if (sequence <= 0) throw new IllegalArgumentException("Frame sequence must be positive");
        return new SpaceRendererFrameSnapshot(sequence, List.of(), 0, 0, List.of());
    }

    public long sequence() { return sequence; }
    public List<Draw> draws() { return draws; }
    public int requiredDraws() { return requiredDraws; }
    public int resolvedDraws() { return draws.size(); }
    public int missingMeshes() { return missingMeshes; }
    public boolean isComplete() {
        return requiredDraws > 0 && missingMeshes == 0 && draws.size() == requiredDraws
                && draws.stream().allMatch(draw -> draw.mesh().isOpen());
    }
    public boolean maySubmit() { return isComplete(); }
    /** Camera-sorted translucent index plans captured for this frame, if camera-aware capture was used. */
    public List<SortedTranslucentDraw> preparedTranslucentDraws() { return preparedTranslucentDraws; }

    /** Number of visible translucent/tripwire section draws requiring sorted indices. */
    public int translucentDrawCount() {
        int count = 0;
        for (Draw draw : draws) {
            if (requiresTranslucentSort(draw.input().layerId())) count++;
        }
        return count;
    }

    /** Estimates packed 16-bit index bytes before allocating per-draw sorted arrays. */
    public long estimatedSortedIndexBytes() {
        long total = 0;
        for (Draw draw : draws) {
            if (requiresTranslucentSort(draw.input().layerId())) {
                total = Math.addExact(total, sortedIndexBytesForVertexCount(draw.mesh().vertexCount()));
            }
        }
        return total;
    }

    static long sortedIndexBytesForVertexCount(int vertexCount) {
        if (vertexCount <= 0 || vertexCount % 4 != 0) {
            throw new IllegalArgumentException("Translucent terrain vertex count must contain complete quads");
        }
        long quadCount = vertexCount / 4L;
        if (quadCount > PrismTerrainTranslucentSorter.MAX_UNSIGNED_SHORT_QUADS) {
            throw new IllegalArgumentException("Translucent section exceeds the unsigned-short quad index limit");
        }
        return Math.multiplyExact(Math.multiplyExact(quadCount, 6L), Short.BYTES);
    }

    /** Builds this complete frame's camera-dependent translucent index plans after budget preflight. */
    public SpaceRendererFrameSnapshot withSortedTranslucentDraws(
            double cameraX, double cameraY, double cameraZ) {
        if (!isComplete()) throw new IllegalStateException("Incomplete terrain frame cannot be sorted for submission");
        if (!Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("Camera position must be finite");
        }
        return new SpaceRendererFrameSnapshot(sequence, draws, requiredDraws,
                missingMeshes, sortedTranslucentDraws(cameraX, cameraY, cameraZ));
    }

    /** Captures and prepares translucent quad order using this frame's camera position. */
    public static SpaceRendererFrameSnapshot capture(long sequence,
            List<DrawInput> inputs, Function<DrawInput, PrismTerrainGpuMesh> meshLookup,
            double cameraX, double cameraY, double cameraZ) {
        if (!Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("Camera position must be finite");
        }
        SpaceRendererFrameSnapshot base = capture(sequence, inputs, meshLookup);
        if (!base.isComplete()) return base;
        return base.withSortedTranslucentDraws(cameraX, cameraY, cameraZ);
    }

    /**
     * Builds camera-dependent far-to-near indices for each translucent section.
     * The section draw order remains the order captured from vanilla; only the
     * quads inside each section are reordered.
     */
    public List<SortedTranslucentDraw> sortedTranslucentDraws(
            double cameraX, double cameraY, double cameraZ) {
        if (!isComplete()) throw new IllegalStateException("Incomplete terrain frame cannot be sorted for submission");
        if (!Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("Camera position must be finite");
        }
        if (translucentDrawCount() > MAX_SORTED_INDEX_DRAWS_PER_FRAME) {
            throw new IllegalStateException("Translucent draw count exceeds the per-frame index limit");
        }
        if (estimatedSortedIndexBytes() > MAX_SORTED_INDEX_BYTES_PER_FRAME) {
            throw new IllegalStateException("Translucent index data exceeds the per-frame byte budget");
        }
        List<SortedTranslucentDraw> sorted = new ArrayList<>();
        for (Draw draw : draws) {
            if (!requiresTranslucentSort(draw.input().layerId())) continue;
            sorted.add(new SortedTranslucentDraw(draw,
                    draw.mesh().sortedIndices(cameraX, cameraY, cameraZ)));
        }
        return List.copyOf(sorted);
    }

    private static boolean requiresTranslucentSort(String layerId) {
        return ChunkSectionLayer.TRANSLUCENT.label().equals(layerId)
                || ChunkSectionLayer.TRIPWIRE.label().equals(layerId);
    }

    public record DrawInput(Object vanillaDraw, SpaceRendererSectionManager.SectionKey section,
            String materialId, PrismFrameStage stage, String layerId, int layerDrawIndex) {
        public DrawInput {
            Objects.requireNonNull(vanillaDraw, "vanillaDraw");
            Objects.requireNonNull(section, "section");
            Objects.requireNonNull(materialId, "materialId");
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(layerId, "layerId");
            if (layerId.isBlank() || layerDrawIndex < 0) {
                throw new IllegalArgumentException("Invalid vanilla terrain draw metadata");
            }
            if (requiresTranslucentSort(layerId) != (stage == PrismFrameStage.BEFORE_TRANSLUCENT)) {
                throw new IllegalArgumentException("Terrain stage does not match the vanilla render layer");
            }
        }
    }

    public record SortedTranslucentDraw(Draw draw, short[] indices) {
        public SortedTranslucentDraw {
            Objects.requireNonNull(draw, "draw");
            indices = Objects.requireNonNull(indices, "indices").clone();
            if (indices.length == 0 || indices.length % 6 != 0) {
                throw new IllegalArgumentException("Sorted translucent indices must contain complete quads");
            }
        }
        @Override public short[] indices() { return indices.clone(); }
        public int indexCount() { return indices.length; }
        void writeIndicesTo(ByteBuffer destination) {
            Objects.requireNonNull(destination, "destination");
            for (short index : indices) destination.putShort(index);
        }
    }

    public record Draw(DrawInput input, PrismTerrainGpuMesh mesh) {
        public Draw {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(mesh, "mesh");
        }
    }
}
