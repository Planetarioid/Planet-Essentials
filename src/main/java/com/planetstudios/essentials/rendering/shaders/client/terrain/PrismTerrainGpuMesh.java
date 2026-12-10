package com.planetstudios.essentials.rendering.shaders.client.terrain;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.Objects;

/** One owned GPU vertex allocation uploaded from an immutable Prism terrain payload. */
public final class PrismTerrainGpuMesh implements AutoCloseable {
    private final int sectionX, sectionY, sectionZ;
    private final String materialId;
    private final com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage stage;
    private final int vertexCount;
    private final long gpuBytes;
    private final String sourceHash;
    private final GpuBuffer vertexBuffer;
    private final int baseVertex;
    private final Runnable releaseAction;
    private final float[] quadCenters;
    private boolean closed;

    private PrismTerrainGpuMesh(PrismTerrainVertexData data, GpuBuffer vertexBuffer, int baseVertex, Runnable releaseAction) {
        sectionX=data.sectionX(); sectionY=data.sectionY(); sectionZ=data.sectionZ();
        materialId=data.materialId(); stage=data.stage(); vertexCount=data.vertexCount();
        gpuBytes=data.byteSize(); sourceHash=data.contentHash(); this.vertexBuffer=vertexBuffer;
        if (!sharedRangeFits(vertexBuffer.size(), baseVertex, vertexCount)) {
            throw new IllegalArgumentException("Terrain mesh range exceeds its backing GPU vertex buffer");
        }
        this.baseVertex = baseVertex;
        this.releaseAction = Objects.requireNonNull(releaseAction, "releaseAction");
        if (data.hasQuadCenters()) {
            quadCenters = new float[Math.multiplyExact(data.quadCount(), 3)];
            for (int i = 0; i < data.quadCount(); i++) {
                quadCenters[i * 3] = data.quadCenterX(i);
                quadCenters[i * 3 + 1] = data.quadCenterY(i);
                quadCenters[i * 3 + 2] = data.quadCenterZ(i);
            }
        } else {
            quadCenters = null;
        }
    }
    public static PrismTerrainGpuMesh upload(GpuDevice device, PrismTerrainVertexData data) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(device, "device"); Objects.requireNonNull(data, "data");
        if (data.layoutVersion()!=PrismTerrainVertexLayout.VERSION
                || data.strideBytes()!=PrismTerrainVertexLayout.STRIDE
                || data.byteSize()!=(long)data.vertexCount()*PrismTerrainVertexLayout.STRIDE) {
            throw new IllegalArgumentException("Unsupported or inconsistent Prism terrain vertex payload");
        }
        PrismTerrainVertexLayout.minecraftVertexFormat();
        ByteBuffer staging=ByteBuffer.allocateDirect(data.byteSize());
        staging.put(data.readOnlyBuffer()).flip();
        GpuBuffer buffer=device.createBuffer(
                () -> "Planet Prism terrain section " + data.sectionX()+","+data.sectionY()+","+data.sectionZ(),
                GpuBuffer.USAGE_VERTEX, staging);
        try {
            return new PrismTerrainGpuMesh(data, buffer, 0, buffer::close);
        } catch (RuntimeException | Error failure) {
            try {
                buffer.close();
            } catch (RuntimeException | Error closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }
    public int sectionX(){return sectionX;} public int sectionY(){return sectionY;} public int sectionZ(){return sectionZ;}
    public String materialId(){return materialId;}
    public com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage stage(){return stage;}
    public int vertexCount(){return vertexCount;}
    public long gpuBytes(){return gpuBytes;}
    public boolean hasQuadCenters() { return quadCenters != null; }
    /** Returns fresh camera-dependent far-to-near indices for this translucent mesh. */
    public short[] sortedIndices(double cameraX, double cameraY, double cameraZ) {
        if (closed) throw new IllegalStateException("Prism terrain GPU mesh is closed");
        if (quadCenters == null) throw new IllegalStateException("Terrain GPU mesh has no translucent sort centers");
        return PrismTerrainTranslucentSorter.sortedIndices(
                quadCenters, sectionX, sectionY, sectionZ, cameraX, cameraY, cameraZ);
    }
    public boolean matches(PrismTerrainVertexData data) {
        return !closed && sourceHash.equals(data.contentHash());
    }
    /** True while this borrowed cache allocation is still usable. */
    public boolean isOpen() { return !closed; }
    /** First vertex of this mesh within its backing GPU buffer. */
    public int baseVertex() { return baseVertex; }

    /**
     * Validates a base-vertex range using the exact V1 vertex stride. Long
     * arithmetic prevents an overflowing end vertex from passing the bounds check.
     */
    static boolean sharedRangeFits(long bufferSizeBytes, int baseVertex, int vertexCount) {
        if (bufferSizeBytes < 0 || baseVertex < 0 || vertexCount <= 0 || vertexCount % 4 != 0) return false;
        long endVertex = (long) baseVertex + (long) vertexCount;
        long endBytes = endVertex * (long) PrismTerrainVertexLayout.STRIDE;
        return endBytes <= bufferSizeBytes;
    }

    /** Creates a mesh view over shared storage; the release callback returns its region after GPU retirement. */
    public static PrismTerrainGpuMesh shared(PrismTerrainVertexData data, GpuBuffer vertexBuffer,
            int baseVertex, Runnable releaseAction) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(vertexBuffer, "vertexBuffer");
        return new PrismTerrainGpuMesh(data, vertexBuffer, baseVertex, releaseAction);
    }

    public GpuBuffer vertexBuffer() {
        if(closed) throw new IllegalStateException("Prism terrain GPU mesh is closed");
        return vertexBuffer;
    }
    @Override public void close() {
        RenderSystem.assertOnRenderThread();
        if(closed) return;
        releaseAction.run();
        closed=true;
    }
}
