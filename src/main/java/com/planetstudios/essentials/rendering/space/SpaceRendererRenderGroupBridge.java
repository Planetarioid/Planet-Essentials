package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuSampler;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;

/**
 * Live, fail-closed preflight at Minecraft's native render-group boundary.
 *
 * <p>Captures the active vanilla state and compares the Space Renderer pipeline
 * against it, but deliberately never cancels vanilla. A matching snapshot is
 * necessary, not sufficient, for replacement.</p>
 */
public final class SpaceRendererRenderGroupBridge {
    private static volatile Preflight lastPreflight =
            new Preflight(0, 0, FallbackReason.NOT_OBSERVED, false);
    /** Borrowed snapshot for the currently executing render-group callback only. */
    private static volatile SpaceRendererVanillaPassSnapshot lastValidatedSnapshot;

    private SpaceRendererRenderGroupBridge() {}

    /** Called synchronously from ChunkSectionsToRender.renderGroup HEAD. */
    public static Preflight preflight(ChunkSectionsToRender input,
            ChunkSectionLayerGroup group, GpuSampler blockAtlasSampler) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(group, "group");
        // Never let a failed preflight expose a snapshot from a previous group/frame.
        lastValidatedSnapshot = null;
        lastSubmissionAttempt = null;

        SpaceRendererDrawPlan groupPlan =
                SpaceRendererCaptureRuntime.currentDrawPlanForGroup(group);
        if (!groupPlan.isReady() || groupPlan.drawCount() == 0) {
            return publish(new Preflight(groupPlan.frameSequence(), 0,
                    FallbackReason.FRAME_NOT_READY, false));
        }
        if (blockAtlasSampler == null) {
            return publish(new Preflight(groupPlan.frameSequence(), groupPlan.drawCount(),
                    FallbackReason.SNAPSHOT_UNAVAILABLE, false));
        }

        try {
            SpaceRendererDrawExecutor.validatePlanResources(
                    groupPlan, SpaceRendererSectionUniformBuffer.DEFAULT_MAX_SECTIONS_PER_FRAME);
        } catch (RuntimeException invalidPlan) {
            return publish(new Preflight(groupPlan.frameSequence(), groupPlan.drawCount(),
                    FallbackReason.DRAW_PLAN_INVALID, false));
        }

        EnumMap<ChunkSectionLayer, List<Object>> plannedDrawsByLayer =
                new EnumMap<>(ChunkSectionLayer.class);
        for (SpaceRendererDrawPlan.Batch batch : groupPlan.batches()) {
            List<Object> plannedDraws = plannedDrawsByLayer.computeIfAbsent(
                    batch.layer(), ignored -> new java.util.ArrayList<>());
            for (SpaceRendererDrawPlan.DrawCommand command : batch.draws()) {
                plannedDraws.add(command.draw().input().vanillaDraw());
            }
        }
        if (!hasCompleteGroupCoverage(List.of(group.layers()),
                input.drawsPerLayer(), plannedDrawsByLayer)) {
            return publish(new Preflight(groupPlan.frameSequence(), groupPlan.drawCount(),
                    FallbackReason.INCOMPLETE_GROUP_COVERAGE, false));
        }

        try {
            SpaceRendererVanillaPassSnapshot snapshot =
                    SpaceRendererVanillaPassSnapshot.capture(input, group, blockAtlasSampler);
            snapshot.validateCurrent(RenderSystem.getDevice(), input, blockAtlasSampler);
            // Complete every readiness check before publishing the borrowed snapshot.
            // If assessment throws, the catch path leaves the callback with no snapshot.
            SpaceRendererVanillaPassSnapshot.CapturedStateReadinessReport report =
                    snapshot.assessCapturedStateReadiness();
            FallbackReason reason = report.capturedStateMatches()
                    ? FallbackReason.RUNTIME_PARITY_UNVERIFIED
                    : FallbackReason.CAPTURED_STATE_MISMATCH;
            lastValidatedSnapshot = snapshot;
            return publish(new Preflight(groupPlan.frameSequence(), groupPlan.drawCount(),
                    reason, true, report.missingResources(), report.pipelineDifferences(),
                    report.wireframe()));
        } catch (RuntimeException failure) {
            return publish(new Preflight(groupPlan.frameSequence(), groupPlan.drawCount(),
                    FallbackReason.SNAPSHOT_UNAVAILABLE, false));
        }
    }

    /**
     * Verifies exact vanilla draw identity coverage for every layer in this
     * native group. Count-only checks can accept a plan containing different
     * draws, so both sides are compared with identity semantics and duplicates
     * are rejected. Planned layers outside the group also fail closed.
     */
    static boolean hasCompleteGroupCoverage(List<ChunkSectionLayer> groupLayers,
            Map<?, ?> vanillaDrawsByLayer,
            Map<ChunkSectionLayer, List<Object>> plannedDrawsByLayer) {
        Objects.requireNonNull(groupLayers, "groupLayers");
        Objects.requireNonNull(vanillaDrawsByLayer, "vanillaDrawsByLayer");
        Objects.requireNonNull(plannedDrawsByLayer, "plannedDrawsByLayer");
        EnumSet<ChunkSectionLayer> expectedLayers =
                EnumSet.noneOf(ChunkSectionLayer.class);
        for (ChunkSectionLayer layer : groupLayers) {
            if (layer == null || !expectedLayers.add(layer)) return false;
        }
        if (!expectedLayers.containsAll(plannedDrawsByLayer.keySet())) return false;

        for (ChunkSectionLayer layer : expectedLayers) {
            Object vanillaValue = vanillaDrawsByLayer.get(layer);
            if (!(vanillaValue instanceof List<?> vanillaDraws)) return false;
            List<Object> plannedDraws = plannedDrawsByLayer.getOrDefault(layer, List.of());
            Set<Object> vanillaIdentities = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Object draw : vanillaDraws) {
                if (draw == null || !vanillaIdentities.add(draw)) return false;
            }
            Set<Object> plannedIdentities = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Object draw : plannedDraws) {
                if (draw == null || !plannedIdentities.add(draw)) return false;
            }
            if (vanillaIdentities.size() != plannedIdentities.size()
                    || !vanillaIdentities.containsAll(plannedIdentities)) return false;
        }
        return true;
    }

    private static Preflight publish(Preflight result) {
        lastPreflight = result;
        return result;
    }

    /**
     * Ends the live native render-group callback and releases its borrowed pass
     * snapshot. Diagnostic preflight/submission results remain available, but
     * no later callback may reuse this group's GPU state.
     *
     * <p>Called only by the render-thread mixin at callback entry/exit.</p>
     */
    public static void endGroup() {
        lastValidatedSnapshot = null;
    }

    /**
     * Clears borrowed callback state and diagnostic results when the active
     * world changes or the client renderer shuts down.
     */
    public static void clearWorldState() {
        RenderSystem.assertOnRenderThread();
        lastValidatedSnapshot = null;
        lastSubmissionAttempt = null;
        lastPreflight = new Preflight(0, 0, FallbackReason.NOT_OBSERVED, false);
    }

    /** Last immutable result for diagnostics; does not own GPU resources. */
    public static Preflight lastPreflight() {
        return lastPreflight;
    }

    /**
     * Returns the validated snapshot for the current render-group callback.
     * This is a borrowed, render-thread-only reference: callers must consume it
     * synchronously before the next preflight. It is null after any failed
     * preflight and does not imply that runtime parity has been proven.
     */
    public static SpaceRendererVanillaPassSnapshot lastValidatedSnapshot() {
        RenderSystem.assertOnRenderThread();
        return lastValidatedSnapshot;
    }

    /** System property required to opt into the not-yet-runtime-verified live renderer. */
    public static final String EXPERIMENTAL_REPLACEMENT_PROPERTY =
            "planetessentials.spaceRenderer.experimentalReplacement";

    private static volatile SpaceRendererDrawExecutor.SubmissionAttempt lastSubmissionAttempt;

    /**
     * Attempts a complete native-group submission only when explicitly enabled.
     * Returns true whenever vanilla must be cancelled: successful submission or
     * an indeterminate post-submission failure. Safe pre-submit failures retain
     * vanilla rendering. This switch is for developer validation, not a release default.
     */
    public static boolean tryExperimentalReplacement(ChunkSectionsToRender input,
            ChunkSectionLayerGroup group, GpuSampler blockAtlasSampler) {
        RenderSystem.assertOnRenderThread();
        if (!Boolean.getBoolean(EXPERIMENTAL_REPLACEMENT_PROPERTY)) return false;

        Preflight preflight = lastPreflight;
        if (!preflight.snapshotValidated()
                || preflight.fallbackReason() != FallbackReason.RUNTIME_PARITY_UNVERIFIED) {
            return false;
        }

        SubmissionContext context;
        try {
            context = currentSubmissionContext();
            if (context == null || context.snapshot().group() != group) return false;
            context.snapshot().validateCurrent(RenderSystem.getDevice(), input, blockAtlasSampler);
        } catch (RuntimeException validationFailure) {
            return false;
        }

        SpaceRendererDrawExecutor.SubmissionAttempt attempt =
                SpaceRendererDrawExecutor.attemptCapturedGroup(
                        context.plan(), context.snapshot(), context.sectionUniforms(),
                        context.cameraX(), context.cameraY(), context.cameraZ());
        lastSubmissionAttempt = attempt;
        if (attempt.state() == SpaceRendererSubmissionGuard.State.FAILED_AFTER_SUBMISSION) {
            com.planetstudios.essentials.PlanetEssentials.LOGGER.error(
                    "Space Renderer group submission became indeterminate; cancelling vanilla to avoid duplicate terrain. Frame {}: {}",
                    attempt.frameSequence(), attempt.failureMessage());
        } else if (attempt.state() == SpaceRendererSubmissionGuard.State.FAILED_BEFORE_SUBMISSION) {
            com.planetstudios.essentials.PlanetEssentials.LOGGER.warn(
                    "Space Renderer group submission failed before GPU submission; retaining vanilla. Frame {}: {}",
                    attempt.frameSequence(), attempt.failureMessage());
        }
        return SpaceRendererGroupReplacementPolicy.decide(attempt).shouldCancelVanilla();
    }

    /** Last terminal experimental submission result, for diagnostics only. */
    public static SpaceRendererDrawExecutor.SubmissionAttempt lastSubmissionAttempt() {
        return lastSubmissionAttempt;
    }

    /**
     * Builds a callback-scoped submission context from the exact frame, camera,
     * pass snapshot, and persistent uniform arena validated for this group.
     * This prepares resources only; it does not submit or cancel vanilla.
     */
    public static SubmissionContext currentSubmissionContext() {
        RenderSystem.assertOnRenderThread();
        Preflight preflight = lastPreflight;
        SpaceRendererVanillaPassSnapshot snapshot = lastValidatedSnapshot;
        if (!isSubmissionContextEligible(preflight, snapshot != null)) return null;
        SpaceRendererCaptureRuntime.CameraPosition camera =
                SpaceRendererCaptureRuntime.currentCameraPosition();
        if (camera.frameSequence() != preflight.frameSequence()) return null;
        SpaceRendererDrawPlan plan = SpaceRendererCaptureRuntime.currentDrawPlanForGroup(snapshot.group());
        if (plan.frameSequence() != preflight.frameSequence() || !plan.isReady()) return null;
        SpaceRendererSectionUniformBuffer uniforms = SpaceRendererSectionUniformBufferRuntime.acquire();
        return new SubmissionContext(plan, snapshot, uniforms, camera.x(), camera.y(), camera.z());
    }

    /**
     * A captured snapshot alone is not enough: every compared pipeline and
     * resource must match, wireframe must be off, and the snapshot must belong
     * to the current callback. Runtime parity remains unverified, so this only
     * authorizes the explicitly experimental submission path.
     */
    static boolean isSubmissionContextEligible(Preflight preflight, boolean hasSnapshot) {
        if (!hasSnapshot || preflight == null || !preflight.snapshotValidated()
                || preflight.fallbackReason() != FallbackReason.RUNTIME_PARITY_UNVERIFIED
                || preflight.wireframe() || !preflight.missingResources().isEmpty()) {
            return false;
        }
        return preflight.pipelineDifferences().values().stream().allMatch(List::isEmpty);
    }

    public record SubmissionContext(SpaceRendererDrawPlan plan,
            SpaceRendererVanillaPassSnapshot snapshot,
            SpaceRendererSectionUniformBuffer sectionUniforms,
            double cameraX, double cameraY, double cameraZ) {
        public SubmissionContext {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(sectionUniforms, "sectionUniforms");
            if (!plan.isReady()
                    || !Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
                throw new IllegalArgumentException("Submission context contains mismatched frame resources");
            }
        }
    }

    public enum FallbackReason {
        NOT_OBSERVED,
        FRAME_NOT_READY,
        INCOMPLETE_GROUP_COVERAGE,
        DRAW_PLAN_INVALID,
        SNAPSHOT_UNAVAILABLE,
        CAPTURED_STATE_MISMATCH,
        RUNTIME_PARITY_UNVERIFIED
    }

    public record Preflight(long frameSequence, int plannedDraws,
            FallbackReason fallbackReason, boolean snapshotValidated,
            Set<String> missingResources,
            Map<ChunkSectionLayer, List<String>> pipelineDifferences,
            boolean wireframe) {
        public Preflight(long frameSequence, int plannedDraws,
                FallbackReason fallbackReason, boolean snapshotValidated) {
            this(frameSequence, plannedDraws, fallbackReason, snapshotValidated,
                    Set.of(), Map.of(), false);
        }

        public Preflight {
            if (frameSequence < 0 || plannedDraws < 0) {
                throw new IllegalArgumentException("Invalid Space Renderer group preflight");
            }
            Objects.requireNonNull(fallbackReason, "fallbackReason");
            Objects.requireNonNull(missingResources, "missingResources");
            Objects.requireNonNull(pipelineDifferences, "pipelineDifferences");
            missingResources = Set.copyOf(missingResources);
            EnumMap<ChunkSectionLayer, List<String>> copy =
                    new EnumMap<>(ChunkSectionLayer.class);
            pipelineDifferences.forEach((layer, values) ->
                    copy.put(Objects.requireNonNull(layer, "layer"),
                            List.copyOf(Objects.requireNonNull(values, "differences"))));
            pipelineDifferences = Map.copyOf(copy);
        }

        /** Intentionally false until full vanilla parity is runtime-verified. */
        public boolean mayReplaceVanilla() {
            return false;
        }
    }
}
