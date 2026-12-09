package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void delayedInvalidationOnlyRemovesOlderRevisions() {
        assertTrue(SpaceRendererGpuCache.isOlderThanRevision(4, 5));
        assertFalse(SpaceRendererGpuCache.isOlderThanRevision(5, 5));
        assertFalse(SpaceRendererGpuCache.isOlderThanRevision(6, 5));
    }

    @Test
    void liveLookupRequiresAnExactCurrentSectionRevision() {
        assertTrue(SpaceRendererGpuCache.matchesRevision(7, 7));
        assertFalse(SpaceRendererGpuCache.matchesRevision(7, 8));
        assertFalse(SpaceRendererGpuCache.matchesRevision(7, 0));
    }

    @Test
    void unloadInvalidationPreservesAnyLaterReloadRevision() {
        assertTrue(SpaceRendererGpuCache.isAtOrBeforeRevision(5, 5));
        assertFalse(SpaceRendererGpuCache.isAtOrBeforeRevision(6, 5));
    }
}
