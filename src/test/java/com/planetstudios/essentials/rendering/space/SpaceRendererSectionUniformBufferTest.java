package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SpaceRendererSectionUniformBufferTest {
    @Test
    void alignsStd140Vec4ToDeviceUniformOffsetAlignment() {
        assertEquals(16, SpaceRendererSectionUniformBuffer.alignedStride(16));
        assertEquals(256, SpaceRendererSectionUniformBuffer.alignedStride(256));
        assertEquals(24, SpaceRendererSectionUniformBuffer.alignedStride(24));
        assertEquals(16, SpaceRendererSectionUniformBuffer.alignedStride(8));
    }

    @Test
    void tracksRemainingCapacityAcrossRenderGroupsInOneFrame() {
        assertEquals(4, SpaceRendererSectionUniformBuffer.remainingCapacity(4, 0));
        assertEquals(2, SpaceRendererSectionUniformBuffer.remainingCapacity(4, 2));
        assertEquals(0, SpaceRendererSectionUniformBuffer.remainingCapacity(4, 4));
    }

    @Test
    void defaultCapacitySupportsHighSectionCounts() {
        assertEquals(16384, SpaceRendererSectionUniformBuffer.DEFAULT_MAX_SECTIONS_PER_FRAME);
    }

    @Test
    void rejectsInvalidUsedSectionCount() {
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererSectionUniformBuffer.remainingCapacity(4, 5));
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererSectionUniformBuffer.remainingCapacity(4, -1));
    }

    @Test
    void rejectsInvalidAlignment() {
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererSectionUniformBuffer.alignedStride(0));
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererSectionUniformBuffer.alignedStride(-256));
    }
}
