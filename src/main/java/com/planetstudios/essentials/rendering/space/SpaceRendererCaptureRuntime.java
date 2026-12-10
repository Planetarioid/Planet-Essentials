package com.planetstudios.essentials.rendering.space;

import com.planetstudios.essentials.PlanetEssentials;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVanillaDrawIndex;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainVertexData;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.core.SectionPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Bridges vanilla section rebuild output into bounded Space Renderer CPU workers and upload handoff. */
public final class SpaceRendererCaptureRuntime {
    private static final int WORKERS = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
    private static final int MAX_IN_FLIGHT = 96;
    private static final int MAX_UPLOAD_ENTRIES = 8192;
    private static final long MAX_UPLOAD_BYTES = 128L * 1024 * 1024;
    private static final int MAX_PENDING_BUILD_ENTRIES = 2048;
    private static final long MAX_PENDING_BUILD_BYTES = 64L * 1024 * 1024;
    private static final long MAX_SORTED_INDEX_BYTES_PER_FRAME = SpaceRendererFrameSnapshot.MAX_SORTED_INDEX_BYTES_PER_FRAME;
    private static final int MAX_SORTED_INDEX_DRAWS_PER_FRAME = SpaceRendererFrameSnapshot.MAX_SORTED_INDEX_DRAWS_PER_FRAME;
    private static final SpaceRendererSectionManager SECTIONS = new SpaceRendererSectionManager();
    private static final SpaceRendererMeshBuildScheduler<SpaceRendererMesh> SCHEDULER =
            new SpaceRendererMeshBuildScheduler<>(WORKERS, MAX_IN_FLIGHT, threadFactory());
    private static final SpaceRendererGpuUploadQueue<SpaceRendererMesh> UPLOADS =
            new SpaceRendererGpuUploadQueue<>(MAX_UPLOAD_ENTRIES, MAX_UPLOAD_BYTES);
    private static final SpaceRendererGpuUploadQueue<PendingBuild> PENDING_BUILDS =
            new SpaceRendererGpuUploadQueue<>(MAX_PENDING_BUILD_ENTRIES, MAX_PENDING_BUILD_BYTES);
    private static final AtomicLong REJECTED_UPLOADS = new AtomicLong();
    private static final AtomicLong REJECTED_MESH_BUILDS = new AtomicLong();
    private static final AtomicLong FAILED_GPU_UPLOADS = new AtomicLong();
    private static volatile String lastSortedIndexRejectReason;
    private static volatile long lastSortedIndexRejectFrame = -1;
    private static final AtomicLong FRAME_SEQUENCE = new AtomicLong();
    private static final SpaceRendererGpuCache GPU_CACHE = new SpaceRendererGpuCache();
    private static volatile SpaceRendererFrameSnapshot currentFrame = SpaceRendererFrameSnapshot.empty(1);
    private static volatile SpaceRendererDrawPlan currentDrawPlan = SpaceRendererDrawPlan.empty(1);
    private static volatile CameraPosition currentCameraPosition = new CameraPosition(0.0, 0.0, 0.0, 1);
    private static final List<SpaceRendererSortedIndexBuffer> SORTED_INDEX_BUFFERS = new ArrayList<>();
    private static GpuDevice sortedIndexOwnerDevice;
    private static long sortedIndexBytes;
    private static volatile boolean pipelinesInitialized;
    private static volatile boolean closed;

    private SpaceRendererCaptureRuntime() {}

    public static boolean isExperimentalRequested() {
        return !closed && Boolean.getBoolean(
                SpaceRendererRenderGroupBridge.EXPERIMENTAL_REPLACEMENT_PROPERTY);
    }

    public static boolean isCaptureEnabled() {
        return captureAllowed(closed, isExperimentalRequested(), pipelinesInitialized);
    }

    /** Called only after both native terrain pipeline registries initialize successfully. */
    public static void markPipelinesInitialized() {
        if (isExperimentalRequested()) pipelinesInitialized = true;
    }

    static boolean captureAllowed(boolean isClosed, boolean experimentalEnabled, boolean pipelinesReady) {
        return !isClosed && experimentalEnabled && pipelinesReady;
    }

    public static SpaceRendererSectionManager.BuildToken beginRebuild(ClientLevel level, SectionPos pos) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        var key = key(level, pos);
        if (!isCaptureEnabled()) {
            // Prism may still use the shared compile callback. Give it an inert
            // Space token without scheduling GPU cleanup or retaining geometry.
            return new SpaceRendererSectionManager.BuildToken(key, 1);
        }
        UPLOADS.removeSection(key);
        PENDING_BUILDS.removeSection(key);
        SpaceRendererSectionManager.BuildToken token = SECTIONS.beginBuild(key);
        // This callback may run after a newer build has already uploaded. The
        // revision cutoff prevents delayed invalidation from deleting that mesh.
        queueGpu(() -> GPU_CACHE.invalidateSectionBefore(key, token.revision()));
        return token;
    }

    /**
     * Copies the exact vertex payload from Minecraft's completed section mesh
     * into Space Renderer-owned CPU/GPU storage. The material alias matches the
     * vanilla draw index while the source payload retains its original data.
     */
    public static boolean publish(SpaceRendererSectionManager.BuildToken token,
            PrismTerrainVertexData data, ChunkSectionLayer layer) {
        if (!isCaptureEnabled() || token == null || data == null || layer == null || !SECTIONS.isCurrent(token)) return false;
        boolean accepted = SCHEDULER.submit(token, 0.0, () -> SpaceRendererMesh.build(
                data, layer, SpaceRendererBlockModelMesher.BLOCK_ATLAS_MATERIAL));
        if (accepted) return true;

        // Worker saturation is temporary. Preserve the immutable CPU payload
        // in a bounded deferred queue instead of losing this section forever.
        PendingBuild pending = new PendingBuild(data, layer);
        String buildKey = buildQueueKey(layer, data.stage());
        if (PENDING_BUILDS.offer(token, buildKey, pending, data.estimatedCpuBytes())) return true;
        REJECTED_MESH_BUILDS.incrementAndGet();
        return false;
    }

    /** Drain on render thread; revision checks discard obsolete worker results before queueing uploads. */
    public static int drainCompletions() {
        if (!isCaptureEnabled()) return 0;
        int queued = 0;
        int processed = 0;
        while (processed < MAX_IN_FLIGHT) {
            // Keep scheduler capacity reserved until the upload queue accepts
            // the mesh. A full upload queue must apply backpressure, not discard
            // completed section geometry.
            var result = SCHEDULER.peekCompletion();
            if (result == null) break;
            if (!result.succeeded()) {
                SCHEDULER.pollCompletion();
                processed++;
                PlanetEssentials.LOGGER.warn("Space Renderer CPU mesh preparation failed for {}",
                        result.token().key(), result.failure());
                continue;
            }
            if (!SECTIONS.isCurrent(result.token())) {
                SCHEDULER.pollCompletion();
                processed++;
                continue;
            }
            SpaceRendererMesh mesh = result.value();
            long byteSize = mesh.source().estimatedCpuBytes();
            if (byteSize > UPLOADS.maxQueuedBytes()) {
                SCHEDULER.pollCompletion();
                processed++;
                REJECTED_UPLOADS.incrementAndGet();
                PlanetEssentials.LOGGER.warn(
                        "Space Renderer mesh for {} exceeds the bounded CPU upload queue budget ({} bytes)",
                        result.token().key(), byteSize);
                continue;
            }
            String queueMaterialKey = mesh.materialId() + "#" + mesh.layer().name()
                    + "#" + mesh.source().stage().name();
            if (!UPLOADS.offer(result.token(), queueMaterialKey, mesh, byteSize)) {
                // Leave this completion at the head. uploadPending frees queue
                // space later in the frame and the next drain retries it.
                break;
            }
            var consumed = SCHEDULER.pollCompletion();
            if (consumed != result) {
                throw new IllegalStateException("Space Renderer completion queue head changed during render-thread drain");
            }
            queued++;
            processed++;
        }
        int scheduled = 0;
        while (scheduled < MAX_IN_FLIGHT && SCHEDULER.availableCapacity() > 0) {
            var pendingBatch = PENDING_BUILDS.pollBatch(1, MAX_PENDING_BUILD_BYTES);
            if (pendingBatch.isEmpty()) break;
            var request = pendingBatch.getFirst();
            if (!SECTIONS.isCurrent(request.token())) continue;
            PendingBuild pending = request.payload();
            boolean accepted = SCHEDULER.submit(request.token(), 0.0, () -> SpaceRendererMesh.build(
                    pending.data(), pending.layer(), SpaceRendererBlockModelMesher.BLOCK_ATLAS_MATERIAL));
            if (!accepted) {
                if (SECTIONS.isCurrent(request.token())
                        && !PENDING_BUILDS.offer(request.token(), request.materialId(),
                                pending, request.byteSize())) {
                    REJECTED_MESH_BUILDS.incrementAndGet();
                }
                break;
            }
            scheduled++;
        }
        return queued;
    }

    /** Render-thread consumer takes a bounded batch and performs the actual graphics upload. */
    public static List<SpaceRendererGpuUploadQueue.UploadRequest<SpaceRendererMesh>> drainUploadBatch(
            int maxRequests, long maxBytes) {
        if (!isCaptureEnabled()) return List.of();
        return UPLOADS.pollBatch(maxRequests, maxBytes);
    }

    public static int uploadPending(GpuDevice device, int maxRequests, long maxBytes) {
        RenderSystem.assertOnRenderThread();
        if (!isCaptureEnabled()) return 0;
        int uploaded = 0;
        for (var request : UPLOADS.peekBatch(maxRequests, maxBytes)) {
            if (!SECTIONS.isCurrent(request.token())) {
                UPLOADS.acknowledge(request);
                continue;
            }
            try {
                if (GPU_CACHE.upload(device, request.token(), request.payload())) {
                    UPLOADS.acknowledge(request);
                    uploaded++;
                } else if (request.payload().source().byteSize() > GPU_CACHE.maxBytes()) {
                    UPLOADS.acknowledge(request);
                    REJECTED_UPLOADS.incrementAndGet();
                } else {
                    // GPU arena pressure is transient. Keep the request in the
                    // queue while the evicted LRU region retires behind its fence.
                    break;
                }
            } catch (RuntimeException failure) {
                UPLOADS.acknowledge(request);
                FAILED_GPU_UPLOADS.incrementAndGet();
                PlanetEssentials.LOGGER.warn("Space Renderer GPU upload failed for {}",
                        request.token().key(), failure);
            }
        }
        return uploaded;
    }

    /**
     * Captures an immutable view of the current vanilla draw list and resolves
     * each draw to a Space Renderer-owned GPU mesh. This is preparation only:
     * incomplete coverage always leaves vanilla rendering in control.
     */
    public static SpaceRendererFrameSnapshot captureVisibleFrame(ClientLevel level,
            ChunkSectionsToRender rendered, PrismTerrainVanillaDrawIndex.Snapshot drawIndex,
            double cameraX, double cameraY, double cameraZ) {
        RenderSystem.assertOnRenderThread();
        long sequence = FRAME_SEQUENCE.incrementAndGet();
        currentCameraPosition = new CameraPosition(cameraX, cameraY, cameraZ, sequence);
        closeSortedIndexBuffers();
        if (sequence <= 0) throw new IllegalStateException("Space Renderer frame sequence exhausted");
        currentDrawPlan = SpaceRendererDrawPlan.empty(sequence);
        if (!isCaptureEnabled() || level == null || rendered == null || drawIndex == null) {
            currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
            return currentFrame;
        }
        try {
            GPU_CACHE.ensureActiveDevice();
        } catch (RuntimeException failure) {
            PlanetEssentials.LOGGER.warn("Space Renderer could not switch to the active GPU device", failure);
            currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
            return currentFrame;
        }

        Map<?, ?> drawsPerLayer = (Map<?, ?>) rendered.drawsPerLayer();
        ArrayList<Object> allDraws = new ArrayList<>();
        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            Object value = drawsPerLayer.get(layer);
            if (!(value instanceof List<?> draws)) {
                currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
                return currentFrame;
            }
            allDraws.addAll(draws);
        }
        if (!drawIndex.isCompleteFor(allDraws)) {
            currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
            return currentFrame;
        }

        ArrayList<SpaceRendererFrameSnapshot.DrawInput> inputs = new ArrayList<>(allDraws.size());
        String dimension = dimensionId(level);
        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            List<?> draws = (List<?>) drawsPerLayer.get(layer);
            PrismFrameStage stage = layer == ChunkSectionLayer.TRANSLUCENT || layer == ChunkSectionLayer.TRIPWIRE
                    ? PrismFrameStage.BEFORE_TRANSLUCENT : PrismFrameStage.BEFORE_ENTITIES;
            for (int index = 0; index < draws.size(); index++) {
                Object draw = draws.get(index);
                PrismTerrainVanillaDrawIndex.DrawDescriptor descriptor = drawIndex.byDraw().get(draw);
                if (descriptor == null || descriptor.layer() != layer || descriptor.layerDrawIndex() != index) {
                    currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
                    return currentFrame;
                }
                var section = new SpaceRendererSectionManager.SectionKey(dimension,
                        descriptor.sectionX(), descriptor.sectionY(), descriptor.sectionZ());
                inputs.add(new SpaceRendererFrameSnapshot.DrawInput(draw, section,
                        descriptor.materialId(), stage, layer.label(), index));
            }
        }
        try {
            currentFrame = SpaceRendererFrameSnapshot.capture(sequence, inputs,
                    input -> GPU_CACHE.meshFor(input.section(), input.materialId(), input.stage(),
                            layerFromLabel(input.layerId()), SECTIONS.currentRevision(input.section())));
            if (currentFrame.isComplete()) {
                int translucentDraws = currentFrame.translucentDrawCount();
                if (translucentDraws > MAX_SORTED_INDEX_DRAWS_PER_FRAME) {
                    rejectSortedIndexFrame(sequence, "translucent draw count exceeded the per-frame limit");
                } else if (currentFrame.estimatedSortedIndexBytes() > MAX_SORTED_INDEX_BYTES_PER_FRAME) {
                    rejectSortedIndexFrame(sequence, "translucent index data exceeded the per-frame byte budget");
                } else {
                    currentFrame = currentFrame.withSortedTranslucentDraws(cameraX, cameraY, cameraZ);
                }
            }
        } catch (RuntimeException | Error failure) {
            // Invalid sort metadata or an unsupported translucent section must
            // never escape into vanilla's render callback. Keep this frame on vanilla.
            rejectSortedIndexFrame(sequence, "translucent index preflight or sorting failed", failure);
            return currentFrame;
        }
        uploadSortedIndexBuffers(RenderSystem.getDevice());
        if (currentFrame.isComplete()) {
            try {
                currentDrawPlan = SpaceRendererDrawPlan.prepare(currentFrame, currentSortedIndexBuffers());
            } catch (RuntimeException failure) {
                currentDrawPlan = SpaceRendererDrawPlan.empty(sequence);
                PlanetEssentials.LOGGER.warn("Space Renderer could not prepare the current material draw plan", failure);
            }
        }
        return currentFrame;
    }

    /**
     * Uploads camera-sorted index plans as bounded, frame-owned GPU resources.
     * This prepares indexed submission; it does not itself draw terrain.
     */
    private static void uploadSortedIndexBuffers(GpuDevice device) {
        RenderSystem.assertOnRenderThread();
        if (device == null || !currentFrame.isComplete()) return;
        long sequence = currentFrame.sequence();
        try {
            List<SpaceRendererFrameSnapshot.SortedTranslucentDraw> sorted =
                    currentFrame.preparedTranslucentDraws();
            if (sorted.isEmpty()) {
                lastSortedIndexRejectReason = null;
                lastSortedIndexRejectFrame = -1;
                return;
            }
            if (sorted.size() > MAX_SORTED_INDEX_DRAWS_PER_FRAME) {
                rejectSortedIndexFrame(sequence, "translucent draw count exceeded the per-frame limit");
                return;
            }
            long requiredBytes = 0;
            for (var draw : sorted) {
                requiredBytes = Math.addExact(requiredBytes,
                        (long) draw.indexCount() * Short.BYTES);
                if (requiredBytes > MAX_SORTED_INDEX_BYTES_PER_FRAME) {
                    rejectSortedIndexFrame(sequence, "translucent index data exceeded the per-frame byte budget");
                    return;
                }
            }

            sortedIndexOwnerDevice = device;
            List<SpaceRendererSortedIndexBuffer> uploaded =
                    SpaceRendererSortedIndexBuffer.uploadFrame(device, sorted);
            SORTED_INDEX_BUFFERS.addAll(uploaded);
            for (SpaceRendererSortedIndexBuffer buffer : uploaded) {
                sortedIndexBytes = Math.addExact(sortedIndexBytes, buffer.gpuBytes());
            }
            lastSortedIndexRejectReason = null;
            lastSortedIndexRejectFrame = -1;
        } catch (RuntimeException | Error failure) {
            closeSortedIndexBuffers();
            rejectSortedIndexFrame(sequence, "translucent index preparation failed", failure);
        }
    }

    private static void rejectSortedIndexFrame(long sequence, String reason) {
        rejectSortedIndexFrame(sequence, reason, null);
    }

    private static void rejectSortedIndexFrame(long sequence, String reason, Throwable failure) {
        currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
        currentDrawPlan = SpaceRendererDrawPlan.empty(sequence);
        if (shouldLogSortedIndexRejection(
                lastSortedIndexRejectReason, lastSortedIndexRejectFrame, reason, sequence)) {
            if (failure == null) {
                PlanetEssentials.LOGGER.warn(
                        "Space Renderer is falling back to vanilla for frame {}: {}", sequence, reason);
            } else {
                PlanetEssentials.LOGGER.warn(
                        "Space Renderer is falling back to vanilla for frame {}: {}", sequence, reason, failure);
            }
            lastSortedIndexRejectReason = reason;
            lastSortedIndexRejectFrame = sequence;
        }
    }

    static boolean shouldLogSortedIndexRejection(
            String previousReason, long previousFrame, String reason, long sequence) {
        Objects.requireNonNull(reason, "reason");
        return !reason.equals(previousReason) || previousFrame < 0
                || sequence < previousFrame || sequence - previousFrame >= 120;
    }

    /**
     * Retires the current frame's sorted indices behind a GPU fence. A later
     * capture may replace the CPU-visible list immediately, but buffers remain
     * alive until commands already submitted by the previous frame have passed.
     */
    private static void closeSortedIndexBuffers() {
        RenderSystem.assertOnRenderThread();
        if (SORTED_INDEX_BUFFERS.isEmpty()) {
            sortedIndexBytes = 0;
            sortedIndexOwnerDevice = null;
            return;
        }
        List<SpaceRendererSortedIndexBuffer> retired = List.copyOf(SORTED_INDEX_BUFFERS);
        SORTED_INDEX_BUFFERS.clear();
        sortedIndexBytes = 0;
        GpuDevice currentDevice = RenderSystem.getDevice();
        boolean sameDevice = sortedIndexOwnerDevice != null
                && sortedIndexOwnerDevice == currentDevice;
        sortedIndexOwnerDevice = null;
        if (sameDevice) {
            RenderSystem.queueFencedTask(() -> closeRetiredSortedIndexBuffers(retired));
        } else {
            // The old device's commands/fence queue no longer exists. Close its
            // buffers directly instead of queuing their retirement on a new device.
            closeRetiredSortedIndexBuffers(retired);
        }
    }

    /** Runs only after the GPU fence associated with the retiring frame completes. */
    private static void closeRetiredSortedIndexBuffers(List<SpaceRendererSortedIndexBuffer> retired) {
        RenderSystem.assertOnRenderThread();
        RuntimeException failure = null;
        for (SpaceRendererSortedIndexBuffer buffer : retired) {
            try { buffer.close(); }
            catch (RuntimeException closeFailure) {
                if (failure == null) failure = closeFailure;
                else failure.addSuppressed(closeFailure);
            }
        }
        if (failure != null) {
            PlanetEssentials.LOGGER.warn("Space Renderer failed to retire one or more sorted index buffers", failure);
        }
    }

    /** Borrowed resources valid only until the next visible-frame capture. */
    public static List<SpaceRendererSortedIndexBuffer> currentSortedIndexBuffers() {
        RenderSystem.assertOnRenderThread();
        return List.copyOf(SORTED_INDEX_BUFFERS);
    }

    public static long currentSortedIndexBytes() {
        RenderSystem.assertOnRenderThread();
        return sortedIndexBytes;
    }

    private static ChunkSectionLayer layerFromLabel(String label) {
        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            if (layer.label().equals(label)) return layer;
        }
        throw new IllegalArgumentException("Unknown vanilla chunk layer: " + label);
    }

    public static SpaceRendererFrameSnapshot currentFrameSnapshot() { return currentFrame; }

    /** Camera coordinates captured atomically with the current visible terrain frame. */
    public static CameraPosition currentCameraPosition() { return currentCameraPosition; }

    public record CameraPosition(double x, double y, double z, long frameSequence) {
        public CameraPosition {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || frameSequence <= 0) {
                throw new IllegalArgumentException("Invalid Space Renderer camera snapshot");
            }
        }
    }

    /** Immutable validated draw batches for the current frame; not yet submitted to a render pass. */
    public static SpaceRendererDrawPlan currentDrawPlan() { return currentDrawPlan; }

    /**
     * Returns the current immutable draw-plan slice owned by a native Minecraft
     * render group. The returned view borrows the same frame resources and must
     * be consumed before the next visible-frame capture retires them.
     */
    public static SpaceRendererDrawPlan currentDrawPlanForGroup(ChunkSectionLayerGroup group) {
        return currentDrawPlan.forGroup(Objects.requireNonNull(group, "group"));
    }

    public static com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainGpuMesh gpuMesh(
            SpaceRendererSectionManager.SectionKey section, String material,
            PrismFrameStage stage) {
        return GPU_CACHE.meshFor(section, material, stage);
    }
    public static int gpuMeshCount() { RenderSystem.assertOnRenderThread(); return GPU_CACHE.size(); }
    public static long gpuBytes() { RenderSystem.assertOnRenderThread(); return GPU_CACHE.currentBytes(); }
    public static long failedGpuUploadCount() { return FAILED_GPU_UPLOADS.get(); }

    public static int pendingUploadCount() { return UPLOADS.size(); }
    public static long pendingUploadBytes() { return UPLOADS.queuedBytes(); }
    public static int pendingCpuBuildCount() { return PENDING_BUILDS.size(); }
    public static long pendingCpuBuildBytes() { return PENDING_BUILDS.queuedBytes(); }
    public static long rejectedUploadCount() { return REJECTED_UPLOADS.get(); }
    public static long rejectedMeshBuildCount() { return REJECTED_MESH_BUILDS.get(); }

    public static void unloadChunk(ClientLevel level, int chunkX, int minSectionY, int maxSectionY, int chunkZ) {
        if (!isCaptureEnabled()) return;
        String dimension = dimensionId(level);
        List<SectionInvalidation> invalidations = new ArrayList<>();
        for (int y = minSectionY; y < maxSectionY; y++) {
            var key = new SpaceRendererSectionManager.SectionKey(dimension, chunkX, y, chunkZ);
            long revision = SECTIONS.currentRevision(key);
            if (SECTIONS.unload(key) && revision > 0) {
                invalidations.add(new SectionInvalidation(key, revision));
            }
            UPLOADS.removeSection(key);
            PENDING_BUILDS.removeSection(key);
        }
        queueGpu(() -> invalidations.forEach(invalidation ->
                GPU_CACHE.invalidateSectionAtOrBefore(invalidation.key(), invalidation.revision())));
    }

    public static void clearWorld(ClientLevel level) {
        if (!isCaptureEnabled() || level == null) return;
        SpaceRendererRenderGroupBridge.clearWorldState();
        String dimension = dimensionId(level);
        long revisionCutoff = SECTIONS.maxRevision();
        SECTIONS.unloadDimension(dimension);
        UPLOADS.removeDimension(dimension);
        PENDING_BUILDS.removeDimension(dimension);
        closeSortedIndexBuffers();
        long sequence = Math.max(1, FRAME_SEQUENCE.incrementAndGet());
        currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
        currentDrawPlan = SpaceRendererDrawPlan.empty(sequence);
        queueGpu(() -> GPU_CACHE.clearDimensionAtOrBefore(dimension, revisionCutoff));
    }

    public static void clearAll() {
        long revisionCutoff = SECTIONS.maxRevision();
        SECTIONS.clearAll();
        UPLOADS.clear();
        PENDING_BUILDS.clear();
        if (RenderSystem.isOnRenderThread()) {
            closeSortedIndexBuffers();
            SpaceRendererRenderGroupBridge.clearWorldState();
        } else {
            queueGpu(() -> {
                closeSortedIndexBuffers();
                SpaceRendererRenderGroupBridge.clearWorldState();
            });
        }
        long sequence = Math.max(1, FRAME_SEQUENCE.incrementAndGet());
        currentFrame = SpaceRendererFrameSnapshot.empty(sequence);
        currentDrawPlan = SpaceRendererDrawPlan.empty(sequence);
        queueGpu(() -> GPU_CACHE.invalidateAllAtOrBefore(revisionCutoff));
    }

    public static void shutdown() {
        if (closed) return;
        pipelinesInitialized = false;
        clearAll();
        // clearAll retires cached meshes; close the shared vertex arena after
        // that cleanup has been queued so its backing GPU buffer is not leaked.
        queueGpu(GPU_CACHE::close);
        SCHEDULER.close();
        // Mark shutdown complete only after every cleanup action was accepted.
        // A synchronous failure leaves the runtime retryable on the next call.
        closed = true;
    }

    private static void queueGpu(Runnable action) {
        if (RenderSystem.isOnRenderThread()) action.run();
        else RenderSystem.queueFencedTask(action::run);
    }
    private record PendingBuild(PrismTerrainVertexData data, ChunkSectionLayer layer) {
        private PendingBuild {
            Objects.requireNonNull(data, "data");
            Objects.requireNonNull(layer, "layer");
        }
    }

    static String buildQueueKey(ChunkSectionLayer layer, PrismFrameStage stage) {
        return "build#" + Objects.requireNonNull(layer, "layer").name()
                + "#" + Objects.requireNonNull(stage, "stage").name();
    }

    private record SectionInvalidation(SpaceRendererSectionManager.SectionKey key, long revision) {}

    private static SpaceRendererSectionManager.SectionKey key(ClientLevel level, SectionPos pos) {
        return new SpaceRendererSectionManager.SectionKey(dimensionId(level), pos.x(), pos.y(), pos.z());
    }

    private static String dimensionId(ClientLevel level) { return level.dimension().toString(); }

    private static ThreadFactory threadFactory() {
        AtomicInteger index = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, "Space Renderer Mesh Builder-" + index.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
