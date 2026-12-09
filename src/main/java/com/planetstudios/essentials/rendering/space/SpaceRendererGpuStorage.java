package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVertexData;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVertexLayout;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Render-thread-owned shared vertex arena for Space Renderer terrain meshes.
 * Mesh regions are returned only when their owning mesh is retired.
 */
public final class SpaceRendererGpuStorage implements AutoCloseable {
    private static final int VERTEX_STRIDE = PrismTerrainVertexLayout.STRIDE;

    private final GpuDevice device;
    private final GpuBuffer vertexBuffer;
    private final SpaceRendererRegionAllocator allocator;
    private boolean closed;

    public SpaceRendererGpuStorage(GpuDevice device, int capacityBytes) {
        RenderSystem.assertOnRenderThread();
        this.device = Objects.requireNonNull(device, "device");
        if (capacityBytes <= 0 || capacityBytes % VERTEX_STRIDE != 0) {
            throw new IllegalArgumentException("Shared terrain storage capacity must be a positive multiple of the vertex stride");
        }
        allocator = new SpaceRendererRegionAllocator(capacityBytes, VERTEX_STRIDE);
        vertexBuffer = device.createBuffer(
                () -> "Planet Essentials Space Renderer shared terrain vertices",
                GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST,
                capacityBytes);
    }

    /** Uploads one immutable payload into a newly reserved, stride-aligned region. */
    public Upload upload(PrismTerrainVertexData data) {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        Objects.requireNonNull(data, "data");
        if (data.layoutVersion() != PrismTerrainVertexLayout.VERSION
                || data.strideBytes() != VERTEX_STRIDE
                || data.byteSize() != Math.multiplyExact(data.vertexCount(), VERTEX_STRIDE)
                || data.vertexCount() <= 0 || data.vertexCount() % 4 != 0) {
            throw new IllegalArgumentException("Unsupported or inconsistent shared terrain vertex payload");
        }

        SpaceRendererRegionAllocator.Allocation allocation = allocator.allocate(data.byteSize());
        if (allocation == null) return null;
        boolean uploaded = false;
        try {
            if (allocation.offsetBytes() % VERTEX_STRIDE != 0) {
                throw new IllegalStateException("Shared terrain allocation is not vertex aligned");
            }
            ByteBuffer staging = ByteBuffer.allocateDirect(data.byteSize());
            staging.put(data.readOnlyBuffer()).flip();
            CommandEncoder encoder = device.createCommandEncoder();
            GpuBufferSlice target = vertexBuffer.slice(allocation.offsetBytes(), data.byteSize());
            encoder.writeToBuffer(target, staging);
            int baseVertex = allocation.offsetBytes() / VERTEX_STRIDE;
            Upload result = new Upload(this, allocation, baseVertex, data.byteSize());
            uploaded = true;
            return result;
        } finally {
            if (!uploaded) allocator.release(allocation);
        }
    }

    private void release(SpaceRendererRegionAllocator.Allocation allocation) {
        RenderSystem.assertOnRenderThread();
        if (closed) return;
        allocator.release(allocation);
    }

    public GpuBuffer vertexBuffer() {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        return vertexBuffer;
    }

    public long allocatedBytes() {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        return allocator.allocatedBytes();
    }

    public int allocationCount() {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        return allocator.allocationCount();
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Shared terrain GPU storage is closed");
    }

    @Override
    public void close() {
        RenderSystem.assertOnRenderThread();
        if (closed) return;
        if (allocator.allocationCount() != 0) {
            throw new IllegalStateException("Cannot close shared terrain storage while mesh regions remain live");
        }
        closed = true;
        vertexBuffer.close();
    }

    /** One live region lease. Close is idempotent and must run after GPU use has retired. */
    public static final class Upload implements AutoCloseable {
        private final SpaceRendererGpuStorage owner;
        private final SpaceRendererRegionAllocator.Allocation allocation;
        private final int baseVertex;
        private final int byteSize;
        private boolean closed;

        private Upload(SpaceRendererGpuStorage owner,
                SpaceRendererRegionAllocator.Allocation allocation, int baseVertex, int byteSize) {
            this.owner = owner;
            this.allocation = allocation;
            this.baseVertex = baseVertex;
            this.byteSize = byteSize;
        }

        public GpuBuffer vertexBuffer() { return owner.vertexBuffer(); }
        public int baseVertex() { return baseVertex; }
        public int byteSize() { return byteSize; }

        @Override
        public void close() {
            RenderSystem.assertOnRenderThread();
            if (closed) return;
            closed = true;
            owner.release(allocation);
        }
    }
}
