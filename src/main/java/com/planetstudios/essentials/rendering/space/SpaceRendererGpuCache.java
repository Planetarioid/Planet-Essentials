package com.planetstudios.essentials.rendering.space;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.planetstudios.essentials.PlanetEssentials;
import com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainGpuMesh;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Render-thread-confined, byte-bounded owner of uploaded Space Renderer terrain meshes. */
public final class SpaceRendererGpuCache implements AutoCloseable {
    public static final long DEFAULT_MAX_BYTES = 128L * 1024L * 1024L;
    private final long maxBytes;
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(32, 0.75f, true);
    private long currentBytes;
    private GpuDevice ownerDevice;
    private SpaceRendererGpuStorage storage;
    private boolean closed;
    public SpaceRendererGpuCache() { this(DEFAULT_MAX_BYTES); }
    private static final long MIN_MESH_BYTES = 4L * com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVertexLayout.STRIDE;

    public SpaceRendererGpuCache(long maxBytes) {
        if (maxBytes < MIN_MESH_BYTES || maxBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("GPU cache budget must fit at least one complete terrain quad and one GPU buffer");
        }
        this.maxBytes = maxBytes;
    }
    public boolean upload(GpuDevice device, SpaceRendererSectionManager.BuildToken token, SpaceRendererMesh mesh) {
        RenderSystem.assertOnRenderThread(); ensureOpen();
        Objects.requireNonNull(device, "device"); Objects.requireNonNull(token, "token"); Objects.requireNonNull(mesh, "mesh");
        if (RenderSystem.getDevice() != device) {
            throw new IllegalArgumentException("GPU cache uploads must target the active Minecraft device");
        }
        ensureDevice(device);
        var source = mesh.source();
        if (token.key().x() != mesh.sectionX() || token.key().y() != mesh.sectionY() || token.key().z() != mesh.sectionZ())
            throw new IllegalArgumentException("Mesh coordinates do not match its section token");
        int bytes = source.byteSize();
        if (bytes <= 0 || bytes > maxBytes) return false;
        Key key = new Key(token.key(), mesh.materialId(), source.stage(), mesh.layer());
        Entry existing = entries.get(key);
        if (existing != null && existing.revision > token.revision()) return false;
        if (existing != null && existing.hash.equals(source.contentHash())) {
            if (existing.revision < token.revision()) {
                entries.put(key, new Entry(existing.mesh, existing.bytes, existing.hash, token.revision()));
            }
            return true;
        }
        // Retire a stale version before allocating its replacement. The region
        // remains unavailable until its GPU fence completes, so the caller
        // retries the upload on a later frame.
        if (existing != null) {
            entries.remove(key);
            currentBytes -= existing.bytes;
            retire(existing.mesh);
        }
        SpaceRendererGpuStorage activeStorage = ensureStorage(device);
        SpaceRendererGpuStorage.Upload allocation = activeStorage.upload(source);
        if (allocation == null) {
            // A full or fragmented arena needs an LRU region to retire. Do not
            // pretend the upload succeeded: the bounded upload queue will retry
            // this request after the fenced release becomes reusable.
            evictLeastRecentlyUsed();
            return false;
        }
        PrismTerrainGpuMesh replacement;
        try {
            replacement = PrismTerrainGpuMesh.shared(source, allocation.vertexBuffer(),
                    allocation.baseVertex(), allocation::close);
        } catch (RuntimeException | Error failure) {
            allocation.close();
            throw failure;
        }
        Entry next = new Entry(replacement, bytes, source.contentHash(), token.revision());
        while (currentBytes > maxBytes - bytes) {
            Iterator<Map.Entry<Key, Entry>> iterator = entries.entrySet().iterator();
            if (!iterator.hasNext()) break;
            Entry eldest = iterator.next().getValue();
            iterator.remove(); currentBytes -= eldest.bytes; retire(eldest.mesh);
        }
        entries.put(key, next); currentBytes += bytes; return true;
    }
    public PrismTerrainGpuMesh meshFor(SpaceRendererSectionManager.SectionKey section, String material, PrismFrameStage stage) {
        return meshFor(section, material, stage, ChunkSectionLayer.SOLID);
    }
    public PrismTerrainGpuMesh meshFor(SpaceRendererSectionManager.SectionKey section, String material,
            PrismFrameStage stage, ChunkSectionLayer layer) {
        return meshForInternal(section, material, stage, layer, 0L);
    }

    /**
     * Revision-aware lookup used by live frame capture. An old GPU mesh is not
     * visible to a new section build, even while its fenced invalidation waits.
     */
    public PrismTerrainGpuMesh meshFor(SpaceRendererSectionManager.SectionKey section, String material,
            PrismFrameStage stage, ChunkSectionLayer layer, long requiredRevision) {
        if (requiredRevision <= 0) return null;
        return meshForInternal(section, material, stage, layer, requiredRevision);
    }

    private PrismTerrainGpuMesh meshForInternal(SpaceRendererSectionManager.SectionKey section,
            String material, PrismFrameStage stage, ChunkSectionLayer layer, long requiredRevision) {
        RenderSystem.assertOnRenderThread(); ensureOpen();
        GpuDevice currentDevice = RenderSystem.getDevice();
        if (currentDevice == null) return null;
        ensureDevice(currentDevice);
        Entry entry = entries.get(new Key(Objects.requireNonNull(section, "section"),
                Objects.requireNonNull(material, "material"), Objects.requireNonNull(stage, "stage"),
                Objects.requireNonNull(layer, "layer")));
        if (entry == null || (requiredRevision > 0 && !matchesRevision(entry.revision, requiredRevision))) {
            return null;
        }
        return entry.mesh;
    }

    static boolean matchesRevision(long entryRevision, long requiredRevision) {
        return requiredRevision > 0 && entryRevision == requiredRevision;
    }
    /** Removes only meshes from revisions older than the newly-started build. */
    public int invalidateSectionBefore(SpaceRendererSectionManager.SectionKey section, long revisionExclusive) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen();
        if (revisionExclusive <= 0) throw new IllegalArgumentException("Revision cutoff must be positive");
        return invalidateMatching(entry -> entry.getKey().section.equals(section)
                && isOlderThanRevision(entry.getValue().revision, revisionExclusive));
    }

    /** Removes meshes owned by an unloaded section revision, preserving any later reload. */
    public int invalidateSectionAtOrBefore(SpaceRendererSectionManager.SectionKey section, long revisionInclusive) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen();
        if (revisionInclusive < 0) throw new IllegalArgumentException("Revision cutoff cannot be negative");
        return invalidateMatching(entry -> entry.getKey().section.equals(section)
                && isAtOrBeforeRevision(entry.getValue().revision, revisionInclusive));
    }

    public int clearDimensionAtOrBefore(String dimension, long revisionInclusive) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen();
        Objects.requireNonNull(dimension, "dimension");
        if (revisionInclusive < 0) throw new IllegalArgumentException("Revision cutoff cannot be negative");
        return invalidateMatching(entry -> entry.getKey().section.dimensionId().equals(dimension)
                && isAtOrBeforeRevision(entry.getValue().revision, revisionInclusive));
    }

    public int invalidateAllAtOrBefore(long revisionInclusive) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen();
        if (revisionInclusive < 0) throw new IllegalArgumentException("Revision cutoff cannot be negative");
        return invalidateMatching(entry -> isAtOrBeforeRevision(entry.getValue().revision, revisionInclusive));
    }

    private int invalidateMatching(java.util.function.Predicate<Map.Entry<Key, Entry>> predicate) {
        int removed = 0;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (predicate.test(entry)) {
                currentBytes -= entry.getValue().bytes;
                retire(entry.getValue().mesh);
                iterator.remove();
                removed++;
            }
        }
        return removed;
    }

    static boolean isOlderThanRevision(long entryRevision, long revisionExclusive) {
        return entryRevision < revisionExclusive;
    }

    static boolean isAtOrBeforeRevision(long entryRevision, long revisionInclusive) {
        return entryRevision <= revisionInclusive;
    }

    public int invalidateSection(SpaceRendererSectionManager.SectionKey section) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen(); int removed = 0;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().section.equals(section)) {
                currentBytes -= entry.getValue().bytes; retire(entry.getValue().mesh); iterator.remove(); removed++;
            }
        }
        return removed;
    }
    public int invalidateChunk(String dimension, int chunkX, int chunkZ) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen(); int removed = 0;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next(); var key = entry.getKey().section;
            if (key.dimensionId().equals(dimension) && key.x() == chunkX && key.z() == chunkZ) {
                currentBytes -= entry.getValue().bytes; retire(entry.getValue().mesh); iterator.remove(); removed++;
            }
        }
        return removed;
    }
    public int clearDimension(String dimension) {
        if (closed) return 0;
        RenderSystem.assertOnRenderThread(); ensureOpen(); int removed = 0;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().section.dimensionId().equals(dimension)) {
                currentBytes -= entry.getValue().bytes; retire(entry.getValue().mesh); iterator.remove(); removed++;
            }
        }
        return removed;
    }
    public void clear() {
        RenderSystem.assertOnRenderThread(); if (closed) return;
        for (Entry entry : entries.values()) retire(entry.mesh);
        entries.clear();
        currentBytes = 0;
    }
    /**
     * GPU buffers belong to the device that created them. On device replacement,
     * old meshes are closed immediately on the render thread rather than being
     * queued behind a fence belonging to the new device.
     */
    private void ensureDevice(GpuDevice current) {
        if (ownerDevice == current) return;
        if (ownerDevice != null) {
            RuntimeException failure = null;
            // Keep failed resources reachable and keep the old device identity
            // until every close succeeds. A later frame can safely retry rather
            // than silently abandoning an allocation from a replaced device.
            for (Entry entry : entries.values()) {
                try { entry.mesh.close(); }
                catch (RuntimeException closeFailure) {
                    if (failure == null) failure = closeFailure;
                    else failure.addSuppressed(closeFailure);
                }
            }
            if (failure == null) {
                entries.clear();
                currentBytes = 0;
            }
            if (failure == null && storage != null) {
                try {
                    storage.close();
                    storage = null;
                } catch (RuntimeException closeFailure) {
                    failure = closeFailure;
                }
            }
            if (failure != null) {
                PlanetEssentials.LOGGER.warn(
                        "Space Renderer could not close every resource from the replaced GPU device; retrying on a later frame",
                        failure);
                throw new IllegalStateException(
                        "Space Renderer GPU device replacement cleanup is incomplete", failure);
            }
        }
        ownerDevice = current;
        // Defer the large arena allocation until the first valid mesh upload.
        storage = null;
    }

    private SpaceRendererGpuStorage ensureStorage(GpuDevice current) {
        ensureDevice(current);
        if (storage == null) {
            storage = new SpaceRendererGpuStorage(
                    current, Math.toIntExact(maxBytes - (maxBytes % 36L)));
        }
        return storage;
    }

    /** Handles device replacement without allocating a new arena when no meshes are uploaded. */
    public void ensureActiveDevice() {
        RenderSystem.assertOnRenderThread();
        ensureOpen();
        GpuDevice current = RenderSystem.getDevice();
        if (current != null) ensureDevice(current);
    }

    /** Retires one least-recently-used region so a failed allocation can retry after its fence. */
    private void evictLeastRecentlyUsed() {
        Iterator<Map.Entry<Key, Entry>> iterator = entries.entrySet().iterator();
        if (!iterator.hasNext()) return;
        Entry eldest = iterator.next().getValue();
        iterator.remove();
        currentBytes -= eldest.bytes;
        retire(eldest.mesh);
    }

    public int size() { RenderSystem.assertOnRenderThread(); ensureOpen(); return entries.size(); }
    public long currentBytes() { RenderSystem.assertOnRenderThread(); ensureOpen(); return currentBytes; }
    public long maxBytes() { return maxBytes; }
    /**
     * Keep replaced or evicted vertex allocations alive until all GPU commands
     * already submitted against the previous frame have completed.
     */
    private static void retire(PrismTerrainGpuMesh mesh) {
        RenderSystem.queueFencedTask(mesh::close);
    }

    private void ensureOpen() { if (closed) throw new IllegalStateException("Space Renderer GPU cache is closed"); }
    @Override public void close() {
        RenderSystem.assertOnRenderThread();
        if (closed) return;
        clear();
        if (storage != null) {
            SpaceRendererGpuStorage retiringStorage = storage;
            // Keep the owner reference until the retirement task is accepted.
            // If queueing fails, a later close can retry instead of leaking it.
            RenderSystem.queueFencedTask(retiringStorage::close);
            storage = null;
        }
        ownerDevice = null;
        closed = true;
    }
    private record Key(SpaceRendererSectionManager.SectionKey section, String material, PrismFrameStage stage, ChunkSectionLayer layer) {}
    private record Entry(PrismTerrainGpuMesh mesh, int bytes, String hash, long revision) {}
}
