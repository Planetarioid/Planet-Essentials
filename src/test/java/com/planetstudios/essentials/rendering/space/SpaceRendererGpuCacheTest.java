package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SpaceRendererGpuCacheTest {
    @Test
    void rejectsBudgetsSmallerThanOneCompleteQuad() {
        assertThrows(IllegalArgumentException.class, () -> new SpaceRendererGpuCache(143));
    }

    @Test
    void acceptsBudgetForOneCompleteQuad() {
        assertDoesNotThrow(() -> new SpaceRendererGpuCache(144));
    }

    @Test
    void rejectsBudgetsLargerThanGpuBufferCapacity() {
        assertThrows(IllegalArgumentException.class,
                () -> new SpaceRendererGpuCache((long) Integer.MAX_VALUE + 1L));
    }
}
