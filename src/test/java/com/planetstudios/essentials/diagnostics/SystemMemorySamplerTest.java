package com.planetstudios.essentials.diagnostics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SystemMemorySamplerTest {
    @Test
    void computesUsedMemoryFromTotalAndFreeBytes() {
        var snapshot = SystemMemorySampler.fromBytes(16_000L, 6_000L);
        assertTrue(snapshot.available());
        assertEquals(10_000L, snapshot.usedBytes());
        assertEquals(16_000L, snapshot.totalBytes());
        assertEquals(0.625, snapshot.usageRatio(), 0.000001);
    }

    @Test
    void marksInvalidOrUnavailableOperatingSystemValuesAsUnavailable() {
        assertFalse(SystemMemorySampler.fromBytes(-1L, -1L).available());
        assertFalse(SystemMemorySampler.fromBytes(0L, 0L).available());
        assertFalse(SystemMemorySampler.fromBytes(100L, -1L).available());
        assertFalse(SystemMemorySampler.fromBytes(100L, 101L).available());
    }

    @Test
    void rejectsInconsistentSnapshots() {
        assertThrows(IllegalArgumentException.class, () -> new SystemMemorySampler.Snapshot(101L, 100L));
        assertThrows(IllegalArgumentException.class, () -> new SystemMemorySampler.Snapshot(-1L, 100L));
    }
}
