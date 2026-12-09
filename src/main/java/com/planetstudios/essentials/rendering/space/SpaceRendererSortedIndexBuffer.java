package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A draw-specific view into one frame-owned GPU index buffer. All translucent
 * section indices for a frame are packed into one allocation to avoid creating
 * hundreds of tiny GPU buffers per frame.
 */
public final class SpaceRendererSortedIndexBuffer implements AutoCloseable {
    private final SpaceRendererFrameSnapshot.Draw draw;
    private final Owner owner;
    private final int firstIndex;
    private final int indexCount;
    private final long gpuBytes;

    private SpaceRendererSortedIndexBuffer(SpaceRendererFrameSnapshot.Draw draw,
            Owner owner, IndexRange range) {
        this.draw = Objects.requireNonNull(draw, "draw");
        this.owner = Objects.requireNonNull(owner, "owner");
        this.firstIndex = range.firstIndex();
        this.indexCount = range.indexCount();
        this.gpuBytes = range.byteSize();
    }

    /** Uploads one packed index allocation and returns one lightweight view per draw. */
    public static List<SpaceRendererSortedIndexBuffer> uploadFrame(GpuDevice device,
            List<SpaceRendererFrameSnapshot.SortedTranslucentDraw> sortedDraws) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(sortedDraws, "sortedDraws");
        if (sortedDraws.isEmpty()) return List.of();

        List<short[]> indexArrays = new ArrayList<>(sortedDraws.size());
        List<Integer> counts = new ArrayList<>(sortedDraws.size());
        for (var sorted : sortedDraws) {
            short[] indices = Objects.requireNonNull(sorted, "sorted draw").indices();
            indexArrays.add(indices);
            counts.add(indices.length);
        }
        List<IndexRange> ranges = layoutIndexCounts(counts);
        long totalBytes = ranges.stream().mapToLong(IndexRange::byteSize).sum();
        int capacity = Math.toIntExact(totalBytes);
        ByteBuffer bytes = ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN);
        for (short[] indices : indexArrays) {
            for (short index : indices) bytes.putShort(index);
        }
        bytes.flip();

        GpuBuffer buffer = device.createBuffer(
                () -> "Space Renderer packed translucent frame indices",
                GpuBuffer.USAGE_INDEX, bytes);
        int totalIndices = Math.addExact(ranges.getLast().firstIndex(), ranges.getLast().indexCount());
        Owner owner = new Owner(buffer, totalIndices);
        try {
            List<SpaceRendererSortedIndexBuffer> views = new ArrayList<>(sortedDraws.size());
            for (int i = 0; i < sortedDraws.size(); i++) {
                views.add(new SpaceRendererSortedIndexBuffer(sortedDraws.get(i).draw(), owner, ranges.get(i)));
            }
            return List.copyOf(views);
        } catch (RuntimeException | Error failure) {
            owner.close();
            throw failure;
        }
    }

    /** Compatibility helper for callers that need a single draw allocation. */
    public static SpaceRendererSortedIndexBuffer upload(GpuDevice device,
            SpaceRendererFrameSnapshot.SortedTranslucentDraw sorted) {
        return uploadFrame(device, List.of(sorted)).getFirst();
    }

    /** Computes non-overlapping index-element ranges for one packed GPU buffer. */
    static List<IndexRange> layoutIndexCounts(List<Integer> indexCounts) {
        Objects.requireNonNull(indexCounts, "indexCounts");
        List<IndexRange> ranges = new ArrayList<>(indexCounts.size());
        int nextIndex = 0;
        for (Integer boxedCount : indexCounts) {
            int count = Objects.requireNonNull(boxedCount, "index count");
            if (count <= 0 || count % 6 != 0) {
                throw new IllegalArgumentException("Sorted indices must contain complete quad triangles");
            }
            long byteSize = (long) count * Short.BYTES;
            ranges.add(new IndexRange(nextIndex, count, byteSize));
            nextIndex = Math.addExact(nextIndex, count);
        }
        return List.copyOf(ranges);
    }

    /** Encodes unsigned-short index bit patterns in the native little-endian GPU format. */
    static ByteBuffer encode(short[] indices) {
        Objects.requireNonNull(indices, "indices");
        if (indices.length == 0 || indices.length % 6 != 0) {
            throw new IllegalArgumentException("Sorted indices must contain complete quad triangles");
        }
        ByteBuffer bytes = ByteBuffer.allocateDirect(Math.multiplyExact(indices.length, Short.BYTES))
                .order(ByteOrder.LITTLE_ENDIAN);
        for (short index : indices) bytes.putShort(index);
        return bytes.flip();
    }

    public SpaceRendererFrameSnapshot.Draw draw() { ensureOpen(); return draw; }
    public GpuBuffer buffer() { ensureOpen(); return owner.buffer; }
    public int firstIndex() { return firstIndex; }
    public int indexCount() { return indexCount; }
    public long gpuBytes() { return gpuBytes; }
    public boolean isOpen() { return owner.isOpen(); }
    public boolean isValidRange() {
        return owner.isOpen() && firstIndex >= 0 && indexCount > 0
                && (long) firstIndex + indexCount <= owner.totalIndexCount;
    }

    private void ensureOpen() {
        if (!owner.isOpen()) throw new IllegalStateException("Space Renderer sorted index buffer is closed");
    }

    @Override public void close() { owner.close(); }

    record IndexRange(int firstIndex, int indexCount, long byteSize) {
        IndexRange {
            if (firstIndex < 0 || indexCount <= 0 || indexCount % 6 != 0
                    || byteSize != (long) indexCount * Short.BYTES) {
                throw new IllegalArgumentException("Invalid packed translucent index range");
            }
        }
    }

    private static final class Owner {
        private final GpuBuffer buffer;
        private final int totalIndexCount;
        private boolean closed;

        private Owner(GpuBuffer buffer, int totalIndexCount) {
            this.buffer = Objects.requireNonNull(buffer, "buffer");
            if (totalIndexCount <= 0) throw new IllegalArgumentException("Packed index buffer must not be empty");
            this.totalIndexCount = totalIndexCount;
        }

        private boolean isOpen() { return !closed; }

        private void close() {
            RenderSystem.assertOnRenderThread();
            if (closed) return;
            closed = true;
            buffer.close();
        }
    }
}
