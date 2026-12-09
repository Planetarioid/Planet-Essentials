package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import java.util.Objects;

/**
 * Submits a preflighted Space Renderer visible-frame plan through the native
 * terrain pipelines. The caller owns the render pass, target, and texture views.
 *
 * <p>The live render-group hook can invoke this executor through an explicit
 * experimental opt-in. The default configuration leaves vanilla in control
 * until in-game visual parity and performance have been verified.</p>
 */
public final class SpaceRendererDrawExecutor {
    private static final String BLOCK_ATLAS_SAMPLER = "Sampler0";
    private static final String LIGHTMAP_SAMPLER = "Sampler2";

    private SpaceRendererDrawExecutor() {}

    /**
     * Resolves every captured vanilla pipeline variant before a pass can submit
     * its first draw. A missing later-layer variant must fail before any earlier
     * layer has already been rendered by Space Renderer.
     */
    static void validateCapturedPipelineVariants(
            SpaceRendererDrawPlan plan, SpaceRendererVanillaPassSnapshot snapshot) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(snapshot, "snapshot");
        for (SpaceRendererDrawPlan.Batch batch : plan.batches()) {
            var vanillaLayer = snapshot.layerPipelines().get(batch.layer());
            if (vanillaLayer == null) {
                throw new IllegalStateException(
                        "Captured vanilla pipeline is missing for terrain layer " + batch.layer());
            }
            SpaceRendererVanillaPipelineCache.resolve(batch.layer(), vanillaLayer);
        }
    }

    /**
     * Selects only the layers belonging to the supplied native Minecraft
     * render group, then submits that immutable slice. This prevents callers
     * from accidentally submitting layers owned by another group.
     */
    public static SubmissionResult submitGroup(RenderPass pass,
            SpaceRendererDrawPlan framePlan,
            ChunkSectionLayerGroup group,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ,
            GpuTextureView blockAtlas, GpuSampler blockAtlasSampler,
            GpuTextureView lightmap, GpuSampler lightmapSampler) {
        Objects.requireNonNull(framePlan, "framePlan");
        Objects.requireNonNull(group, "group");
        return submit(pass, framePlan.forGroup(group), sectionUniforms,
                cameraX, cameraY, cameraZ, blockAtlas, blockAtlasSampler, lightmap, lightmapSampler);
    }

    /**
     * Submits one native group using only the resources captured at that
     * group's boundary. The caller must open the pass from the same snapshot.
     */
    public static SubmissionResult submitGroup(RenderPass pass,
            SpaceRendererDrawPlan framePlan,
            SpaceRendererVanillaPassSnapshot snapshot,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(snapshot, "snapshot");
        snapshot.validateCurrent(RenderSystem.getDevice());
        SpaceRendererDrawPlan groupPlan = framePlan.forGroup(snapshot.group());
        validateCapturedPipelineVariants(groupPlan, snapshot);
        validatePlanBeforeSubmission(groupPlan, sectionUniforms, cameraX, cameraY, cameraZ);
        return submitInternal(pass, groupPlan, sectionUniforms,
                cameraX, cameraY, cameraZ,
                snapshot.blockAtlas(), snapshot.blockAtlasSampler(),
                snapshot.lightmap(), snapshot.lightmapSampler(),
                snapshot.defaultUniforms(), snapshot.modelView(), snapshot, null, true);
    }

    /**
     * Owns the complete native-group pass lifecycle: validate the captured
     * resources, select only this group's layers, skip empty groups without
     * opening a pass, and close the single no-clear pass even if submission
     * fails. This is an explicit primitive; the live renderer hook remains
     * responsible for choosing vanilla fallback before calling it.
     */
    public static SubmissionResult submitCapturedGroup(
            SpaceRendererDrawPlan framePlan,
            SpaceRendererVanillaPassSnapshot snapshot,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(framePlan, "framePlan");
        Objects.requireNonNull(snapshot, "snapshot");
        snapshot.validateCurrent(RenderSystem.getDevice());
        SpaceRendererDrawPlan groupPlan = framePlan.forGroup(snapshot.group());
        if (!groupPlan.isReady() || groupPlan.drawCount() <= 0) {
            return new SubmissionResult(groupPlan.frameSequence(), 0);
        }
        validateCapturedPipelineVariants(groupPlan, snapshot);
        validatePlanBeforeSubmission(groupPlan, sectionUniforms,
                cameraX, cameraY, cameraZ);
        try (RenderPass pass = snapshot.openPass(
                RenderSystem.getDevice(), "Planet Essentials Space Renderer " + snapshot.group())) {
            return submitInternal(pass, groupPlan, sectionUniforms,
                    cameraX, cameraY, cameraZ,
                    snapshot.blockAtlas(), snapshot.blockAtlasSampler(),
                    snapshot.lightmap(), snapshot.lightmapSampler(),
                    snapshot.defaultUniforms(), snapshot.modelView(), snapshot, null, true);
        }
    }

    /**
     * Attempts one captured native-group submission and reports whether a
     * caller may still safely fall back to vanilla.
     *
     * <p>All validation and pass creation happen before the guard enters
     * SUBMITTING. Once draw submission begins, any exception is treated as
     * indeterminate: some GPU work may already have been queued, so rendering
     * vanilla as well could duplicate terrain.</p>
     */
    public static SubmissionAttempt attemptCapturedGroup(
            SpaceRendererDrawPlan framePlan,
            SpaceRendererVanillaPassSnapshot snapshot,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(framePlan, "framePlan");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(sectionUniforms, "sectionUniforms");

        SpaceRendererDrawPlan groupPlan;
        try {
            snapshot.validateCurrent(RenderSystem.getDevice());
            groupPlan = framePlan.forGroup(snapshot.group());
            if (!groupPlan.isReady() || groupPlan.drawCount() <= 0) {
                return new SubmissionAttempt(framePlan.frameSequence(),
                        SpaceRendererSubmissionGuard.State.SKIPPED,
                        0, true, null, null);
            }
            validateCapturedPipelineVariants(groupPlan, snapshot);
            validatePlanBeforeSubmission(groupPlan, sectionUniforms,
                    cameraX, cameraY, cameraZ);
        } catch (RuntimeException failure) {
            return new SubmissionAttempt(framePlan.frameSequence(),
                    SpaceRendererSubmissionGuard.State.FAILED_BEFORE_SUBMISSION,
                    0, true, failure.getClass().getName(), String.valueOf(failure.getMessage()));
        }

        SpaceRendererSubmissionGuard guard =
                new SpaceRendererSubmissionGuard(groupPlan.frameSequence(), groupPlan.drawCount());
        RenderPass pass;
        try {
            pass = snapshot.openPass(RenderSystem.getDevice(),
                    "Planet Essentials Space Renderer " + snapshot.group());
        } catch (RuntimeException failure) {
            guard.failBeforeSubmission();
            return attemptFromFailure(guard, failure);
        }

        SubmissionResult submitted;
        try (pass) {
            // The snapshot and plan were validated before opening the pass.
            // Transition the guard immediately before the first indexed draw,
            // not before harmless uniform/pipeline setup that can still fall
            // back to vanilla safely.
            submitted = submitInternal(pass, groupPlan, sectionUniforms,
                    cameraX, cameraY, cameraZ,
                    snapshot.blockAtlas(), snapshot.blockAtlasSampler(),
                    snapshot.lightmap(), snapshot.lightmapSampler(),
                    snapshot.defaultUniforms(), snapshot.modelView(), snapshot,
                    guard::beginSubmission, true);
        } catch (RuntimeException failure) {
            if (guard.state() == SpaceRendererSubmissionGuard.State.PREPARED) {
                guard.failBeforeSubmission();
            } else {
                guard.failAfterSubmission();
            }
            return attemptFromFailure(guard, failure);
        }

        try {
            guard.complete(submitted.submittedDraws());
        } catch (RuntimeException failure) {
            guard.failAfterSubmission();
            return attemptFromFailure(guard, failure);
        }
        return new SubmissionAttempt(submitted.frameSequence(), guard.state(),
                submitted.submittedDraws(), false, null, null);
    }

    private static SubmissionAttempt attemptFromFailure(
            SpaceRendererSubmissionGuard guard, RuntimeException failure) {
        int submittedDraws = guard.state() == SpaceRendererSubmissionGuard.State.FAILED_BEFORE_SUBMISSION
                ? 0 : -1;
        return new SubmissionAttempt(guard.frameSequence(), guard.state(),
                submittedDraws, guard.mayUseVanillaFallback(),
                failure.getClass().getName(), String.valueOf(failure.getMessage()));
    }

    /** Immutable result of an all-or-nothing group attempt. */
    public record SubmissionAttempt(long frameSequence,
            SpaceRendererSubmissionGuard.State state, int submittedDraws,
            boolean vanillaFallbackSafe, String failureType, String failureMessage) {
        public SubmissionAttempt {
            if (frameSequence <= 0 || submittedDraws < -1) {
                throw new IllegalArgumentException("Invalid Space Renderer submission attempt");
            }
            Objects.requireNonNull(state, "state");
            if ((failureType == null) != (failureMessage == null)) {
                throw new IllegalArgumentException("Failure type and message must be supplied together");
            }
            boolean hasFailure = failureType != null;
            switch (state) {
                case SKIPPED -> requireOutcome(submittedDraws == 0 && vanillaFallbackSafe && !hasFailure);
                case FAILED_BEFORE_SUBMISSION ->
                        requireOutcome(submittedDraws == 0 && vanillaFallbackSafe && hasFailure);
                case COMPLETED -> requireOutcome(submittedDraws > 0 && !vanillaFallbackSafe && !hasFailure);
                case FAILED_AFTER_SUBMISSION ->
                        requireOutcome(submittedDraws == -1 && !vanillaFallbackSafe && hasFailure);
                case PREPARED, SUBMITTING ->
                        throw new IllegalArgumentException("A submission attempt must have a terminal state");
            }
        }

        private static void requireOutcome(boolean valid) {
            if (!valid) {
                throw new IllegalArgumentException("Submission result fields do not match its terminal state");
            }
        }

        public boolean submitted() {
            return state == SpaceRendererSubmissionGuard.State.COMPLETED;
        }
    }

    /**
     * Submits every draw in a complete immutable plan. The uniform arena shares
     * one ring slot across all native groups with the same frame sequence and
     * rotates only when the next frame begins.
     */
    public static SubmissionResult submit(RenderPass pass,
            SpaceRendererDrawPlan plan,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ,
            GpuTextureView blockAtlas, GpuSampler blockAtlasSampler,
            GpuTextureView lightmap, GpuSampler lightmapSampler) {
        return submitInternal(pass, plan, sectionUniforms, cameraX, cameraY, cameraZ,
                blockAtlas, blockAtlasSampler, lightmap, lightmapSampler,
                null, null, null, null, false);
    }

    private static SubmissionResult submitInternal(RenderPass pass,
            SpaceRendererDrawPlan plan,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ,
            GpuTextureView blockAtlas, GpuSampler blockAtlasSampler,
            GpuTextureView lightmap, GpuSampler lightmapSampler,
            SpaceRendererVanillaPassSnapshot.DefaultUniformInputs capturedUniforms,
            Matrix4f capturedModelView,
            SpaceRendererVanillaPassSnapshot capturedSnapshot,
            Runnable beforeFirstDraw,
            boolean prevalidated) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(pass, "pass");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(sectionUniforms, "sectionUniforms");
        Objects.requireNonNull(blockAtlas, "blockAtlas");
        Objects.requireNonNull(blockAtlasSampler, "blockAtlasSampler");
        Objects.requireNonNull(lightmap, "lightmap");
        Objects.requireNonNull(lightmapSampler, "lightmapSampler");
        if (!plan.isReady() || plan.drawCount() <= 0) {
            return new SubmissionResult(plan.frameSequence(), 0);
        }
        if (!prevalidated) {
            validatePlanBeforeSubmission(plan, sectionUniforms, cameraX, cameraY, cameraZ);
        } else if (!Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("Camera coordinates must be finite");
        }

        int submitted = 0;
        sectionUniforms.beginGroup(plan.frameSequence());
        try {
            GpuBufferSlice[] uniformSlices = new GpuBufferSlice[plan.drawCount()];
            int uniformWriteIndex = 0;
            sectionUniforms.beginUpload(plan.drawCount());
            for (SpaceRendererDrawPlan.Batch batch : plan.batches()) {
                for (SpaceRendererDrawPlan.DrawCommand command : batch.draws()) {
                    if (uniformWriteIndex >= uniformSlices.length) {
                        throw new IllegalStateException("Space Renderer draw plan exceeded its uniform slice count");
                    }
                    var section = command.draw().input().section();
                    uniformSlices[uniformWriteIndex++] = sectionUniforms.upload(
                            section.x(), section.y(), section.z(), cameraX, cameraY, cameraZ);
                }
            }
            if (uniformWriteIndex != uniformSlices.length) {
                throw new IllegalStateException("Space Renderer draw plan did not fill its uniform slice array");
            }
            sectionUniforms.endUpload();

            var dynamicTransforms = RenderSystem.getDynamicUniforms().writeTransform(
                    capturedModelView == null ? RenderSystem.getModelViewMatrix() : capturedModelView,
                    new Vector4f(1.0f),
                    new Vector3f(),
                    new Matrix4f());

            int uniformReadIndex = 0;
            for (SpaceRendererDrawPlan.Batch batch : plan.batches()) {
                pass.setPipeline(capturedSnapshot == null
                        ? pipelineForLayer(batch.layer())
                        : SpaceRendererVanillaPipelineCache.resolve(
                                batch.layer(), capturedSnapshot.layerPipelines().get(batch.layer())));
                if (capturedUniforms == null) {
                    RenderSystem.bindDefaultUniforms(pass);
                } else {
                    capturedUniforms.bindTo(pass, SpaceRendererTerrainPipelines.requiredCapturedUniforms());
                }
                pass.setUniform("DynamicTransforms", dynamicTransforms);
                pass.bindTexture(BLOCK_ATLAS_SAMPLER, blockAtlas, blockAtlasSampler);
                pass.bindTexture(LIGHTMAP_SAMPLER, lightmap, lightmapSampler);

                if (batch.draws().isEmpty()) continue;
                GpuBuffer batchVertexBuffer = batch.draws().getFirst().draw().mesh().vertexBuffer();
                pass.setVertexBuffer(0, batchVertexBuffer);
                if (batch.translucent()) {
                    pass.setIndexBuffer(batch.draws().getFirst().sortedIndices().buffer(),
                            VertexFormat.IndexType.SHORT);
                } else {
                    var sequential = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
                    int maximumIndexCount = 0;
                    for (SpaceRendererDrawPlan.DrawCommand command : batch.draws()) {
                        maximumIndexCount = Math.max(maximumIndexCount, command.indexCount());
                    }
                    pass.setIndexBuffer(sequential.getBuffer(maximumIndexCount), sequential.type());
                }

                for (SpaceRendererDrawPlan.DrawCommand command : batch.draws()) {
                    var draw = command.draw();
                    var mesh = draw.mesh();
                    if (!mesh.isOpen() || mesh.vertexBuffer() != batchVertexBuffer) {
                        throw new IllegalStateException("Space Renderer batch references a retired or mismatched vertex buffer");
                    }

                    if (uniformReadIndex >= uniformSlices.length) {
                        throw new IllegalStateException("Space Renderer draw has no prepared section uniform slice");
                    }
                    GpuBufferSlice uniformSlice = uniformSlices[uniformReadIndex++];
                    SpaceRendererSectionUniformBuffer.bind(pass, uniformSlice);

                    SpaceRendererSortedIndexBuffer sorted = command.sortedIndices();
                    if (batch.translucent()) {
                        if (sorted == null || !sorted.isOpen()
                                || sorted.draw() != draw || sorted.indexCount() != command.indexCount()
                                || !sorted.isValidRange()
                                || sorted.buffer() != batch.draws().getFirst().sortedIndices().buffer()) {
                            throw new IllegalStateException("Translucent draw has no valid frame-owned sorted index buffer");
                        }
                    } else if (sorted != null) {
                        throw new IllegalStateException("Opaque draw unexpectedly owns sorted indices");
                    }

                    if (beforeFirstDraw != null) {
                        beforeFirstDraw.run();
                        beforeFirstDraw = null;
                    }
                    pass.drawIndexed(mesh.baseVertex(),
                            batch.translucent() ? sorted.firstIndex() : 0,
                            command.indexCount(), 1);
                    submitted++;
                }
            }
            if (uniformReadIndex != uniformSlices.length) {
                throw new IllegalStateException("Space Renderer did not consume every prepared uniform slice");
            }
            return new SubmissionResult(plan.frameSequence(), submitted);
        } finally {
            sectionUniforms.endGroup();
        }
    }

    static void validatePlanBeforeSubmission(SpaceRendererDrawPlan plan,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ) {
        Objects.requireNonNull(sectionUniforms, "sectionUniforms");
        if (!Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("Camera coordinates must be finite");
        }
        validatePlanResources(plan, sectionUniforms.remainingSectionsInFrame(plan.frameSequence()));
    }

    static void validatePlanResources(SpaceRendererDrawPlan plan, int maxSectionsPerFrame) {
        Objects.requireNonNull(plan, "plan");
        if (maxSectionsPerFrame <= 0) {
            throw new IllegalArgumentException("Section uniform capacity must be positive");
        }
        if (!plan.isReady() || plan.drawCount() <= 0) return;
        if (plan.drawCount() > maxSectionsPerFrame) {
            throw new IllegalArgumentException("Visible draw plan exceeds the section uniform frame capacity");
        }

        int validatedDraws = 0;
        for (SpaceRendererDrawPlan.Batch batch : plan.batches()) {
            pipelineForLayer(batch.layer());
            if (batch.translucent() != SpaceRendererDrawPlan.requiresSortedIndices(batch.layer())) {
                throw new IllegalArgumentException("Terrain batch translucency does not match its vanilla layer");
            }
            GpuBuffer batchVertexBuffer = null;
            GpuBuffer batchSortedIndexBuffer = null;
            for (SpaceRendererDrawPlan.DrawCommand command : batch.draws()) {
                var draw = command.draw();
                var mesh = draw.mesh();
                if (batchVertexBuffer == null) batchVertexBuffer = mesh.vertexBuffer();
                else if (mesh.vertexBuffer() != batchVertexBuffer) {
                    throw new IllegalStateException("Space Renderer batch spans multiple vertex buffers");
                }
                if (!mesh.isOpen() || mesh.vertexCount() <= 0 || mesh.vertexCount() % 4 != 0
                        || command.indexCount() != SpaceRendererDrawPlan.indexCount(mesh.vertexCount())) {
                    throw new IllegalStateException("Space Renderer draw plan contains an invalid or retired mesh");
                }
                SpaceRendererSortedIndexBuffer sorted = command.sortedIndices();
                if (batch.translucent()) {
                    if (sorted == null || !sorted.isOpen()
                            || sorted.draw() != draw || sorted.indexCount() != command.indexCount()
                            || !sorted.isValidRange()) {
                        throw new IllegalStateException(
                                "Translucent draw has no valid frame-owned sorted index buffer");
                    }
                    if (batchSortedIndexBuffer == null) batchSortedIndexBuffer = sorted.buffer();
                    else if (sorted.buffer() != batchSortedIndexBuffer) {
                        throw new IllegalStateException("Space Renderer translucent batch spans multiple index buffers");
                    }
                } else if (sorted != null) {
                    throw new IllegalStateException("Opaque draw unexpectedly owns sorted indices");
                }
                validatedDraws = Math.addExact(validatedDraws, 1);
            }
        }
        if (validatedDraws != plan.drawCount()) {
            throw new IllegalStateException("Space Renderer draw plan count does not match its batches");
        }
    }

    public static com.mojang.blaze3d.pipeline.RenderPipeline pipelineForLayer(ChunkSectionLayer layer) {
        Objects.requireNonNull(layer, "layer");
        if (layer == ChunkSectionLayer.SOLID) return SpaceRendererTerrainPipelines.SOLID;
        if (layer == ChunkSectionLayer.CUTOUT) return SpaceRendererTerrainPipelines.CUTOUT;
        if (layer == ChunkSectionLayer.TRANSLUCENT) return SpaceRendererTerrainPipelines.TRANSLUCENT;
        if (layer == ChunkSectionLayer.TRIPWIRE) return SpaceRendererTerrainPipelines.TRIPWIRE;
        throw new IllegalArgumentException("Unsupported vanilla terrain layer: " + layer);
    }

    public record SubmissionResult(long frameSequence, int submittedDraws) {
        public SubmissionResult {
            if (frameSequence <= 0 || submittedDraws < 0) {
                throw new IllegalArgumentException("Invalid Space Renderer submission result");
            }
        }
    }
}
