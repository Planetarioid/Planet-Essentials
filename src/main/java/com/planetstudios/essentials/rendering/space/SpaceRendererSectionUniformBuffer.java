package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.MappableRingBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

/**
 * Frame-scoped, triple-buffered GPU storage shared by all native render groups in a frame.
 *
 * <p>Each section receives an aligned 16-byte std140 slice. One mapped upload
 * phase fills all slices for a native render group, then closes before any draw
 * reads the buffer. The ring rotates once when the next frame sequence begins,
 * never once per render group.</p>
 */
public final class SpaceRendererSectionUniformBuffer implements AutoCloseable {
    public static final int DEFAULT_MAX_SECTIONS_PER_FRAME = 16384;

    private final int maxSectionsPerFrame;
    private final int stride;
    private final MappableRingBuffer ring;
    private int nextSection;
    private long frameSequence;
    private int uploadStartSection = -1;
    private int uploadSectionCount;
    private boolean frameOpen;
    private GpuBuffer.MappedView mappedView;
    private ByteBuffer mappedData;
    private boolean closed;

    public SpaceRendererSectionUniformBuffer() {
        this(DEFAULT_MAX_SECTIONS_PER_FRAME);
    }

    public SpaceRendererSectionUniformBuffer(int maxSectionsPerFrame) {
        RenderSystem.assertOnRenderThread();
        if (maxSectionsPerFrame <= 0) {
            throw new IllegalArgumentException("Section uniform capacity must be positive");
        }
        this.maxSectionsPerFrame = maxSectionsPerFrame;
        this.stride = alignedStride(RenderSystem.getDevice().getUniformOffsetAlignment());
        int capacityBytes = Math.multiplyExact(stride, maxSectionsPerFrame);
        this.ring = new MappableRingBuffer(
                () -> "Space Renderer section uniform ring",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
                capacityBytes);
    }

    /**
     * Starts one native render group. Groups with the same frame sequence share
     * the same ring slot and continue allocating section slices after prior groups.
     */
    public void beginGroup(long requestedFrameSequence) {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        if (requestedFrameSequence <= 0) {
            throw new IllegalArgumentException("Space Renderer frame sequence must be positive");
        }
        if (frameOpen) throw new IllegalStateException("Space Renderer uniform group is already open");
        if (mappedView != null) throw new IllegalStateException("Space Renderer uniform upload is still mapped");
        if (requestedFrameSequence < frameSequence) {
            throw new IllegalArgumentException("Space Renderer frame sequence moved backwards");
        }
        if (requestedFrameSequence > frameSequence) {
            if (frameSequence > 0) ring.rotate();
            frameSequence = requestedFrameSequence;
            nextSection = 0;
        }
        frameOpen = true;
    }

    /** Remaining section slices available to a native group in the requested frame. */
    public int remainingSectionsInFrame(long requestedFrameSequence) {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        if (requestedFrameSequence <= 0) {
            throw new IllegalArgumentException("Space Renderer frame sequence must be positive");
        }
        if (requestedFrameSequence < frameSequence) return 0;
        int used = requestedFrameSequence == frameSequence ? nextSection : 0;
        return remainingCapacity(maxSectionsPerFrame, used);
    }

    static int remainingCapacity(int maximum, int used) {
        if (maximum <= 0 || used < 0 || used > maximum) {
            throw new IllegalArgumentException("Invalid Space Renderer section uniform capacity");
        }
        return maximum - used;
    }

    /**
     * Maps only this group's contiguous section range. Earlier groups in the
     * same frame may already be in flight, so their uniform slices are never
     * included in a later group's writable mapping.
     */
    public void beginUpload(int sectionCount) {
        RenderSystem.assertOnRenderThread();
        ensureFrameOpen();
        if (mappedView != null) throw new IllegalStateException("Space Renderer uniform upload is already mapped");
        if (sectionCount <= 0 || sectionCount > remainingCapacity(maxSectionsPerFrame, nextSection)) {
            throw new IllegalArgumentException("Space Renderer uniform upload range exceeds frame capacity");
        }
        uploadStartSection = nextSection;
        uploadSectionCount = sectionCount;
        int offset = Math.multiplyExact(uploadStartSection, stride);
        int byteSize = Math.multiplyExact(uploadSectionCount, stride);
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        mappedView = encoder.mapBuffer(
                ring.currentBuffer().slice(offset, byteSize), false, true);
        mappedData = mappedView.data().order(ByteOrder.nativeOrder());
    }

    /** Closes the single mapped upload view before any draw reads the uniform buffer. */
    public void endUpload() {
        RenderSystem.assertOnRenderThread();
        ensureFrameOpen();
        if (mappedView == null) throw new IllegalStateException("Space Renderer uniform upload is not mapped");
        GpuBuffer.MappedView retiring = mappedView;
        retiring.close();
        mappedView = null;
        mappedData = null;
        uploadStartSection = -1;
        uploadSectionCount = 0;
    }

    /**
     * Writes one camera-relative section origin and returns the exact UBO slice
     * to bind as the SpaceRendererSection uniform for that section's draw.
     */
    public GpuBufferSlice upload(int sectionX, int sectionY, int sectionZ,
            double cameraX, double cameraY, double cameraZ) {
        RenderSystem.assertOnRenderThread();
        ensureFrameOpen();
        if (nextSection >= maxSectionsPerFrame) {
            throw new IllegalStateException("Space Renderer section uniform frame capacity exceeded");
        }

        if (mappedData == null) {
            throw new IllegalStateException("Space Renderer uniform upload phase has not started");
        }
        int localSection = nextSection - uploadStartSection;
        if (localSection < 0 || localSection >= uploadSectionCount) {
            throw new IllegalStateException("Section uniform upload exceeded the mapped group range");
        }
        int localOffset = Math.multiplyExact(localSection, stride);
        int globalOffset = Math.multiplyExact(nextSection, stride);
        SpaceRendererSectionUniformData.write(mappedData, localOffset,
                sectionX, sectionY, sectionZ, cameraX, cameraY, cameraZ);
        GpuBufferSlice destination = ring.currentBuffer().slice(
                globalOffset, SpaceRendererSectionUniformData.BYTE_SIZE);
        nextSection++;
        return destination;
    }

    /** Binds one slice returned by this arena to the custom terrain pipeline. */
    public static void bind(RenderPass pass, GpuBufferSlice sectionUniform) {
        Objects.requireNonNull(pass, "pass");
        Objects.requireNonNull(sectionUniform, "sectionUniform");
        pass.setUniform("SpaceRendererSection", sectionUniform);
    }

    /**
     * Ends this native group. The ring remains selected for later groups in the
     * same frame and rotates only when beginGroup observes a new frame sequence.
     */
    public void endGroup() {
        RenderSystem.assertOnRenderThread();
        ensureFrameOpen();
        if (mappedView != null) endUpload();
        frameOpen = false;
    }

    public int uploadedSections() {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        return nextSection;
    }

    public int maxSectionsPerFrame() { return maxSectionsPerFrame; }
    public int strideBytes() { return stride; }
    public int capacityBytes() { return Math.multiplyExact(stride, maxSectionsPerFrame); }

    static int alignedStride(int uniformOffsetAlignment) {
        if (uniformOffsetAlignment <= 0) {
            throw new IllegalArgumentException("Uniform offset alignment must be positive");
        }
        int alignment = Math.max(16, uniformOffsetAlignment);
        int remainder = SpaceRendererSectionUniformData.BYTE_SIZE % alignment;
        return remainder == 0 ? SpaceRendererSectionUniformData.BYTE_SIZE
                : Math.addExact(SpaceRendererSectionUniformData.BYTE_SIZE, alignment - remainder);
    }

    private void ensureFrameOpen() {
        ensureOpen();
        if (!frameOpen) throw new IllegalStateException("Space Renderer uniform frame is not open");
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Space Renderer section uniform buffer is closed");
    }

    @Override
    public void close() {
        RenderSystem.assertOnRenderThread();
        if (closed) return;
        if (frameOpen) {
            throw new IllegalStateException("Cannot close Space Renderer uniform buffer during an open frame");
        }
        ring.close();
        closed = true;
    }
}
