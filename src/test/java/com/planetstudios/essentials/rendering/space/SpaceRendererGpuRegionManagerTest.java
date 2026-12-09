package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpaceRendererGpuRegionManagerTest {
    private static SpaceRendererSectionManager.SectionKey key(int x) {
        return new SpaceRendererSectionManager.SectionKey("minecraft:overworld", x, 0, 0);
    }

    @Test
    void replacementCommitsTransactionally() {
        var allocator = new SpaceRendererRegionAllocator(1024, 64);
        var manager = new SpaceRendererGpuRegionManager(allocator);
        var first = manager.reserveReplacement(key(0), 128);
        manager.commitReplacement(first);
        var old = manager.allocationFor(key(0));
        var next = manager.reserveReplacement(key(0), 256);
        assertEquals(old, manager.allocationFor(key(0)));
        manager.commitReplacement(next);
        assertEquals(next.next(), manager.allocationFor(key(0)));
        assertEquals(256, manager.allocatedBytes());
    }

    @Test
    void rollbackPreservesOldRange() {
        var allocator = new SpaceRendererRegionAllocator(512, 64);
        var manager = new SpaceRendererGpuRegionManager(allocator);
        var first = manager.reserveReplacement(key(0), 128);
        manager.commitReplacement(first);
        var next = manager.reserveReplacement(key(0), 192);
        manager.rollbackReplacement(next);
        assertEquals(first.next(), manager.allocationFor(key(0)));
        assertEquals(128, manager.allocatedBytes());
    }

    @Test
    void failedReserveKeepsOldRange() {
        var allocator = new SpaceRendererRegionAllocator(256, 64);
        var manager = new SpaceRendererGpuRegionManager(allocator);
        var first = manager.reserveReplacement(key(0), 192);
        manager.commitReplacement(first);
        assertNull(manager.reserveReplacement(key(0), 128));
        assertEquals(first.next(), manager.allocationFor(key(0)));
    }

    @Test
    void releaseSectionCancelsPendingReplacementAndReleasesBothRanges() {
        var allocator = new SpaceRendererRegionAllocator(512, 64);
        var manager = new SpaceRendererGpuRegionManager(allocator);
        var first = manager.reserveReplacement(key(0), 128);
        manager.commitReplacement(first);
        var pending = manager.reserveReplacement(key(0), 192);

        assertTrue(manager.releaseSection(key(0)));
        assertNull(manager.allocationFor(key(0)));
        assertEquals(0, manager.allocatedBytes());
        assertThrows(IllegalStateException.class, () -> manager.commitReplacement(pending));
        assertThrows(IllegalStateException.class, () -> manager.rollbackReplacement(pending));
    }

    @Test
    void releaseSectionCancelsPendingOnlyReservations() {
        var allocator = new SpaceRendererRegionAllocator(256, 64);
        var manager = new SpaceRendererGpuRegionManager(allocator);
        var pending = manager.reserveReplacement(key(0), 128);

        assertTrue(manager.releaseSection(key(0)));
        assertEquals(0, manager.allocatedBytes());
        assertThrows(IllegalStateException.class, () -> manager.rollbackReplacement(pending));
    }

    @Test
    void releaseDimensionCancelsEveryPendingReservationInDimension() {
        var allocator = new SpaceRendererRegionAllocator(512, 64);
        var manager = new SpaceRendererGpuRegionManager(allocator);
        var first = manager.reserveReplacement(key(0), 128);
        manager.commitReplacement(first);
        var pendingA = manager.reserveReplacement(key(0), 64);
        var pendingB = manager.reserveReplacement(key(1), 64);
        manager.reserveReplacement(new SpaceRendererSectionManager.SectionKey("minecraft:the_nether", 0, 0, 0), 64);

        assertEquals(1, manager.releaseDimension("minecraft:overworld"));
        assertEquals(64, manager.allocatedBytes());
        assertThrows(IllegalStateException.class, () -> manager.rollbackReplacement(pendingA));
        assertThrows(IllegalStateException.class, () -> manager.rollbackReplacement(pendingB));
    }
}
