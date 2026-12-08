package com.planetstudios.essentials.rendering.space;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVertex;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVertexData;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.phys.shapes.Shapes;

/**
 * Builds CPU-only fluid geometry from immutable section snapshots.
 *
 * <p>Surface corner heights use a weighted neighborhood average so sloped
 * fluid surfaces follow the same broad shape as vanilla fluid rendering.</p>
 */
public final class SpaceRendererFluidMesher {
    private SpaceRendererFluidMesher() {}

    public static List<FluidGeometry> build(SpaceRendererSectionSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Map<String, List<Quad>> byFluid = new LinkedHashMap<>();

        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    var sample = snapshot.fluidSample(x, y, z);
                    if (sample == null) continue;

                    List<Quad> quads = byFluid.computeIfAbsent(sample.typeId(), ignored -> new ArrayList<>());
                    CornerHeights heights = cornerHeights(snapshot, sample.typeId(), x, y, z);
                    int light = snapshot.packedLight(x, y, z);
                    var visual = snapshot.fluidVisual(x, y, z);
                    var stillSprite = visual == null ? null : visual.still();
                    var flowingSprite = visual == null ? null : visual.flowing();
                    var overlaySprite = visual == null ? null : visual.overlay();
                    int tintColor = visual == null ? -1 : visual.tintColor();

                    var above = snapshot.fluidSample(x, y + 1, z);
                    boolean sameFluidAbove = above != null && sample.typeId().equals(above.typeId());
                    var aboveState = snapshot.blockState(x, y + 1, z);
                    float minTopHeight = Math.min(Math.min(heights.northWest(), heights.southWest()),
                            Math.min(heights.southEast(), heights.northEast()));
                    boolean renderTop = !sameFluidAbove
                            && !isFaceOccludedByState(Direction.UP, minTopHeight, aboveState);

                    var below = snapshot.fluidSample(x, y - 1, z);
                    boolean sameFluidBelow = below != null && sample.typeId().equals(below.typeId());
                    var belowState = snapshot.blockState(x, y - 1, z);
                    boolean renderBottom = !isFaceOccludedByState(Direction.UP, 1.0f,
                            snapshot.blockState(x, y, z))
                            && !sameFluidBelow
                            && !isFaceOccludedByState(Direction.DOWN, 0.8888889f, belowState);
                    float bottomOffset = renderBottom ? 0.001f : 0.0f;

                    if (renderBottom) {
                        quads.add(bottomQuad(x, y, z, bottomOffset, snapshot.packedLight(x, y - 1, z),
                                stillSprite, tintColor));
                    }
                    if (renderTop) {
                        var topSprite = sample.flowX() == 0.0f && sample.flowZ() == 0.0f
                                ? stillSprite : flowingSprite;
                        quads.add(topQuad(x, y, z, heights,
                                sample.flowX(), sample.flowZ(), light, topSprite, tintColor));
                    }

                    appendSide(snapshot, quads, sample.typeId(), x, y, z,
                            0, -1, heights.northEast(), heights.northWest(), light, bottomOffset, flowingSprite, overlaySprite, tintColor);
                    appendSide(snapshot, quads, sample.typeId(), x, y, z,
                            0, 1, heights.southWest(), heights.southEast(), light, bottomOffset, flowingSprite, overlaySprite, tintColor);
                    appendSide(snapshot, quads, sample.typeId(), x, y, z,
                            -1, 0, heights.northWest(), heights.southWest(), light, bottomOffset, flowingSprite, overlaySprite, tintColor);
                    appendSide(snapshot, quads, sample.typeId(), x, y, z,
                            1, 0, heights.southEast(), heights.northEast(), light, bottomOffset, flowingSprite, overlaySprite, tintColor);
                }
            }
        }

        List<FluidGeometry> result = new ArrayList<>(byFluid.size());
        for (var entry : byFluid.entrySet()) {
            if (!entry.getValue().isEmpty()) result.add(new FluidGeometry(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(result);
    }

    /**
     * Converts captured fluid quads into the shared translucent terrain payload format.
     * The payload is suitable for the existing bounded upload/cache path; actual draw
     * submission remains gated by vanilla draw-list coverage.
     */
    public static java.util.Optional<SpaceRendererBlockModelMesher.LayeredPayload> buildTerrainPayload(
            SpaceRendererSectionSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        List<FluidGeometry> geometries = build(snapshot);
        if (geometries.isEmpty()) return java.util.Optional.empty();

        var key = snapshot.key();
        var builder = PrismTerrainVertexData.builder(key.x(), key.y(), key.z(),
                SpaceRendererBlockModelMesher.BLOCK_ATLAS_MATERIAL, PrismFrameStage.BEFORE_TRANSLUCENT);
        List<Float> centers = new ArrayList<>();
        for (FluidGeometry geometry : geometries) {
            for (Quad quad : geometry.quads()) {
                builder.addQuad(toTerrainVertex(quad.a(), quad.tintColor()), toTerrainVertex(quad.b(), quad.tintColor()),
                        toTerrainVertex(quad.c(), quad.tintColor()), toTerrainVertex(quad.d(), quad.tintColor()));
                centers.add((quad.a().x() + quad.b().x() + quad.c().x() + quad.d().x()) * 0.25f);
                centers.add((quad.a().y() + quad.b().y() + quad.c().y() + quad.d().y()) * 0.25f);
                centers.add((quad.a().z() + quad.b().z() + quad.c().z() + quad.d().z()) * 0.25f);
            }
        }
        if (centers.isEmpty()) return java.util.Optional.empty();
        float[] sortCenters = new float[centers.size()];
        for (int i = 0; i < centers.size(); i++) sortCenters[i] = centers.get(i);
        builder.quadCenters(sortCenters);
        return java.util.Optional.of(new SpaceRendererBlockModelMesher.LayeredPayload(
                ChunkSectionLayer.TRANSLUCENT, builder.build()));
    }

    private static PrismTerrainVertex toTerrainVertex(Vertex vertex, int tintColor) {
        int color = vertexColor(tintColor);
        int packedNormal = (Math.round(vertex.normalX()) & 0xFF)
                | ((Math.round(vertex.normalY()) & 0xFF) << 8)
                | ((Math.round(vertex.normalZ()) & 0xFF) << 16);
        return new PrismTerrainVertex(vertex.x(), vertex.y(), vertex.z(), vertex.u(), vertex.v(),
                color, vertex.packedLight(), 0, packedNormal);
    }

    private static int vertexColor(int tintColor) {
        // Fluid handler colors are ARGB; Prism's packed vertex color uses the same
        // four byte channels in the renderer's existing normalized color attribute.
        return PrismTerrainVertexData.packArgbAsRgba8(tintColor == -1 ? 0xFFFFFFFF : tintColor);
    }

    static CornerHeights cornerHeights(SpaceRendererSectionSnapshot snapshot,
            String typeId, int x, int y, int z) {
        float self = surfaceHeight(snapshot, typeId, x, y, z);
        float north = surfaceHeight(snapshot, typeId, x, y, z - 1);
        float south = surfaceHeight(snapshot, typeId, x, y, z + 1);
        float west = surfaceHeight(snapshot, typeId, x - 1, y, z);
        float east = surfaceHeight(snapshot, typeId, x + 1, y, z);

        float northEast = averageCorner(snapshot, typeId, self, north, east, x + 1, y, z - 1);
        float northWest = averageCorner(snapshot, typeId, self, north, west, x - 1, y, z - 1);
        float southEast = averageCorner(snapshot, typeId, self, south, east, x + 1, y, z + 1);
        float southWest = averageCorner(snapshot, typeId, self, south, west, x - 1, y, z + 1);
        return new CornerHeights(northWest, southWest, southEast, northEast);
    }

    private static float surfaceHeight(SpaceRendererSectionSnapshot snapshot,
            String typeId, int x, int y, int z) {
        var sample = snapshot.fluidSample(x, y, z);
        if (sample != null && typeId.equals(sample.typeId())) {
            var above = snapshot.fluidSample(x, y + 1, z);
            return above != null && typeId.equals(above.typeId())
                    ? 1.0f : clampHeight(sample.ownHeight());
        }
        return snapshot.blockState(x, y, z).isSolid() ? -1.0f : 0.0f;
    }

    private static float averageCorner(SpaceRendererSectionSnapshot snapshot, String typeId,
            float self, float firstSide, float secondSide, int cornerX, int y, int cornerZ) {
        if (firstSide >= 1.0f || secondSide >= 1.0f) return 1.0f;

        float weightedTotal = 0.0f;
        float totalWeight = 0.0f;
        if (firstSide > 0.0f || secondSide > 0.0f) {
            float diagonal = surfaceHeight(snapshot, typeId, cornerX, y, cornerZ);
            if (diagonal >= 1.0f) return 1.0f;
            if (diagonal >= 0.8f) {
                weightedTotal += diagonal * 10.0f;
                totalWeight += 10.0f;
            } else if (diagonal >= 0.0f) {
                weightedTotal += diagonal;
                totalWeight += 1.0f;
            }
        }

        if (self >= 0.8f) {
            weightedTotal += self * 10.0f;
            totalWeight += 10.0f;
        } else if (self >= 0.0f) {
            weightedTotal += self;
            totalWeight += 1.0f;
        }
        if (firstSide >= 0.8f) {
            weightedTotal += firstSide * 10.0f;
            totalWeight += 10.0f;
        } else if (firstSide >= 0.0f) {
            weightedTotal += firstSide;
            totalWeight += 1.0f;
        }
        if (secondSide >= 0.8f) {
            weightedTotal += secondSide * 10.0f;
            totalWeight += 10.0f;
        } else if (secondSide >= 0.0f) {
            weightedTotal += secondSide;
            totalWeight += 1.0f;
        }

        return totalWeight == 0.0f ? clampHeight(self) : weightedTotal / totalWeight;
    }

    private static void appendSide(SpaceRendererSectionSnapshot snapshot, List<Quad> output,
            String typeId, int x, int y, int z, int dx, int dz,
            float firstTop, float secondTop, int light, float bottomOffset,
            SpaceRendererSectionSnapshot.FluidSprite flowingSprite,
            SpaceRendererSectionSnapshot.FluidSprite overlaySprite, int tintColor) {
        int neighborX = x + dx;
        int neighborZ = z + dz;
        var neighborState = snapshot.blockState(neighborX, y, neighborZ);
        Direction direction = dx < 0 ? Direction.WEST : dx > 0 ? Direction.EAST
                : dz < 0 ? Direction.NORTH : Direction.SOUTH;
        var ownState = snapshot.blockState(x, y, z);
        if (isFaceOccludedByState(direction.getOpposite(), 1.0f, ownState)) return;

        var neighbor = snapshot.fluidSample(neighborX, y, neighborZ);
        if (neighbor != null && typeId.equals(neighbor.typeId())) return;
        if (isFaceOccludedByState(direction, Math.max(firstTop, secondTop), neighborState)) return;
        if (firstTop <= 0.0f && secondTop <= 0.0f) return;

        float faceX = x + (dx > 0 ? 1.0f : 0.0f);
        float faceZ = z + (dz > 0 ? 1.0f : 0.0f);
        float nx = dx;
        float nz = dz;
        Vertex bottomA;
        Vertex bottomB;
        Vertex topA;
        Vertex topB;

        if (dx > 0) {
            bottomA = vertex(faceX, y + bottomOffset, z + 1, 0, 1, light, nx, 0, nz);
            bottomB = vertex(faceX, y + bottomOffset, z, 1, 1, light, nx, 0, nz);
            topA = vertex(faceX, y + firstTop, z + 1, 0, 0, light, nx, 0, nz);
            topB = vertex(faceX, y + secondTop, z, 1, 0, light, nx, 0, nz);
        } else if (dx < 0) {
            bottomA = vertex(faceX, y + bottomOffset, z, 0, 1, light, nx, 0, nz);
            bottomB = vertex(faceX, y + bottomOffset, z + 1, 1, 1, light, nx, 0, nz);
            topA = vertex(faceX, y + firstTop, z, 0, 0, light, nx, 0, nz);
            topB = vertex(faceX, y + secondTop, z + 1, 1, 0, light, nx, 0, nz);
        } else if (dz > 0) {
            bottomA = vertex(x, y + bottomOffset, faceZ, 0, 1, light, nx, 0, nz);
            bottomB = vertex(x + 1, y + bottomOffset, faceZ, 1, 1, light, nx, 0, nz);
            topA = vertex(x, y + firstTop, faceZ, 0, 0, light, nx, 0, nz);
            topB = vertex(x + 1, y + secondTop, faceZ, 1, 0, light, nx, 0, nz);
        } else {
            bottomA = vertex(x + 1, y + bottomOffset, faceZ, 0, 1, light, nx, 0, nz);
            bottomB = vertex(x, y + bottomOffset, faceZ, 1, 1, light, nx, 0, nz);
            topA = vertex(x + 1, y + firstTop, faceZ, 0, 0, light, nx, 0, nz);
            topB = vertex(x, y + secondTop, faceZ, 1, 0, light, nx, 0, nz);
        }

        // Fabric's optional third fluid sprite is specifically the overlay behind
        // occluding transparent blocks such as glass and leaves.
        boolean overlayBlock = neighborState.getBlock() instanceof HalfTransparentBlock
                || neighborState.getBlock() instanceof LeavesBlock;
        boolean lava = snapshot.fluidState(x, y, z).is(FluidTags.LAVA);
        var sideSprite = overlaySprite != null && !lava && overlayBlock
                ? overlaySprite : flowingSprite;
        output.add(new Quad(withSpriteUv(bottomA, sideSprite), withSpriteUv(bottomB, sideSprite),
                withSpriteUv(topB, sideSprite), withSpriteUv(topA, sideSprite),
                sideSprite == null ? null : sideSprite.atlasId(), tintColor));
    }

    private static Quad bottomQuad(int x, int y, int z, float offset, int light,
            SpaceRendererSectionSnapshot.FluidSprite sprite, int tintColor) {
        float u0 = sprite == null ? 0.0f : sprite.u0();
        float u1 = sprite == null ? 1.0f : sprite.u1();
        float v0 = sprite == null ? 0.0f : sprite.v0();
        float v1 = sprite == null ? 1.0f : sprite.v1();
        return new Quad(
                vertex(x, y + offset, z + 1, u0, v1, light, 0, -1, 0),
                vertex(x, y + offset, z, u0, v0, light, 0, -1, 0),
                vertex(x + 1, y + offset, z, u1, v0, light, 0, -1, 0),
                vertex(x + 1, y + offset, z + 1, u1, v1, light, 0, -1, 0),
                sprite == null ? null : sprite.atlasId(), tintColor);
    }

    /** Mirrors vanilla's voxel-face occlusion test for a fluid face. */
    private static boolean isFaceOccludedByState(Direction direction, float height,
            net.minecraft.world.level.block.state.BlockState state) {
        var occluder = state.getFaceOcclusionShape(direction.getOpposite());
        if (occluder == Shapes.empty()) return false;
        if (occluder == Shapes.block()) {
            boolean fullBlock = height == 1.0f;
            return direction != Direction.UP || fullBlock;
        }
        var fluidFace = Shapes.box(0.0, 0.0, 0.0, 1.0, height, 1.0);
        return Shapes.blockOccludes(fluidFace, occluder, direction);
    }

    private static Quad topQuad(int x, int y, int z, CornerHeights heights,
            float flowX, float flowZ, int light,
            SpaceRendererSectionSnapshot.FluidSprite sprite, int tintColor) {
        float u00;
        float u01;
        float u10;
        float u11;
        float v00;
        float v01;
        float v10;
        float v11;
        if (flowX == 0.0f && flowZ == 0.0f) {
            u00 = mapU(0.0f, sprite);
            v00 = mapV(0.0f, sprite);
            u01 = u00;
            v01 = mapV(1.0f, sprite);
            u10 = mapU(1.0f, sprite);
            v10 = v01;
            u11 = u10;
            v11 = v00;
        } else {
            float angle = (float) Math.atan2(flowZ, flowX) - ((float) Math.PI / 2.0f);
            float s = (float) Math.sin(angle) * 0.25f;
            float c = (float) Math.cos(angle) * 0.25f;
            u00 = mapU(0.5f + (-c - s), sprite);
            v00 = mapV(0.5f - c + s, sprite);
            u01 = mapU(0.5f - c + s, sprite);
            v01 = mapV(0.5f + c + s, sprite);
            u10 = mapU(0.5f + c + s, sprite);
            v10 = mapV(0.5f + c - s, sprite);
            u11 = mapU(0.5f + c - s, sprite);
            v11 = mapV(0.5f - c - s, sprite);
        }
        return new Quad(
                vertex(x, y + heights.northWest(), z, u00, v00, light, 0, 1, 0),
                vertex(x, y + heights.southWest(), z + 1, u01, v01, light, 0, 1, 0),
                vertex(x + 1, y + heights.southEast(), z + 1, u10, v10, light, 0, 1, 0),
                vertex(x + 1, y + heights.northEast(), z, u11, v11, light, 0, 1, 0),
                sprite == null ? null : sprite.atlasId(), tintColor);
    }

    private static float mapU(float u, SpaceRendererSectionSnapshot.FluidSprite sprite) {
        return sprite == null ? u : sprite.u0() + u * (sprite.u1() - sprite.u0());
    }

    private static float mapV(float v, SpaceRendererSectionSnapshot.FluidSprite sprite) {
        return sprite == null ? v : sprite.v0() + v * (sprite.v1() - sprite.v0());
    }

    private static Vertex withSpriteUv(Vertex vertex, SpaceRendererSectionSnapshot.FluidSprite sprite) {
        return new Vertex(vertex.x(), vertex.y(), vertex.z(),
                mapU(vertex.u(), sprite), mapV(vertex.v(), sprite), vertex.packedLight(),
                vertex.normalX(), vertex.normalY(), vertex.normalZ());
    }

    private static Vertex vertex(float x, float y, float z, float u, float v,
            int light, float nx, float ny, float nz) {
        return new Vertex(x, y, z, u, v, light, nx, ny, nz);
    }

    private static float clampHeight(float height) {
        return Math.max(0.0f, Math.min(1.0f, height));
    }

    record CornerHeights(float northWest, float southWest, float southEast, float northEast) {}

    public record Vertex(float x, float y, float z, float u, float v,
            int packedLight, float normalX, float normalY, float normalZ) {}

    public record Quad(Vertex a, Vertex b, Vertex c, Vertex d, String atlasId, int tintColor) {
        public Quad {
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
        }
    }

    public record FluidGeometry(String typeId, List<Quad> quads) {
        public FluidGeometry {
            Objects.requireNonNull(typeId, "typeId");
            quads = List.copyOf(Objects.requireNonNull(quads, "quads"));
        }
        public int quadCount() { return quads.size(); }
    }
}
