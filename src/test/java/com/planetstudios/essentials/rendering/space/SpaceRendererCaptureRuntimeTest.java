package com.planetstudios.essentials.rendering.space;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpaceRendererCaptureRuntimeTest {
    @Test
    void captureRequiresExplicitExperimentalOptInAndAnOpenRuntime() {
        assertFalse(SpaceRendererCaptureRuntime.captureAllowed(false, false, false));
        assertFalse(SpaceRendererCaptureRuntime.captureAllowed(false, true, false));
        assertFalse(SpaceRendererCaptureRuntime.captureAllowed(true, true, true));
        assertTrue(SpaceRendererCaptureRuntime.captureAllowed(false, true, true));
    }

    @Test
    void sortedIndexRejectionLoggingIsRateLimitedWithoutHidingNewReasons() {
        assertTrue(SpaceRendererCaptureRuntime.shouldLogSortedIndexRejection(null, -1, "budget", 1));
        assertFalse(SpaceRendererCaptureRuntime.shouldLogSortedIndexRejection("budget", 1, "budget", 120));
        assertTrue(SpaceRendererCaptureRuntime.shouldLogSortedIndexRejection("budget", 1, "budget", 121));
        assertTrue(SpaceRendererCaptureRuntime.shouldLogSortedIndexRejection("budget", 1, "unsupported", 2));
    }

    @Test
    void deferredBuildKeysRemainDistinctAcrossNativeLayers() {
        assertNotEquals(
                SpaceRendererCaptureRuntime.buildQueueKey(
                        ChunkSectionLayer.SOLID, PrismFrameStage.BEFORE_ENTITIES),
                SpaceRendererCaptureRuntime.buildQueueKey(
                        ChunkSectionLayer.CUTOUT, PrismFrameStage.BEFORE_ENTITIES));
    }
}
