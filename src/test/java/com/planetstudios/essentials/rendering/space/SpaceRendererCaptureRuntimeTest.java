package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpaceRendererCaptureRuntimeTest {
    @Test
    void captureRequiresExplicitExperimentalOptInAndAnOpenRuntime() {
        assertFalse(SpaceRendererCaptureRuntime.captureAllowed(false, false, false));
        assertFalse(SpaceRendererCaptureRuntime.captureAllowed(false, true, false));
        assertFalse(SpaceRendererCaptureRuntime.captureAllowed(true, true, true));
        assertTrue(SpaceRendererCaptureRuntime.captureAllowed(false, true, true));
    }
}
