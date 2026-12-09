package com.planetstudios.essentials.diagnostics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CpuTelemetrySamplerTest {
    @Test
    void preservesIndependentProcessAndSystemReadings() {
        var snapshot = CpuTelemetrySampler.fromLoads(0.375, 0.8125);
        assertTrue(snapshot.processAvailable());
        assertTrue(snapshot.systemAvailable());
        assertEquals(0.375, snapshot.processLoad(), 0.000001);
        assertEquals(0.8125, snapshot.systemLoad(), 0.000001);
    }

    @Test
    void keepsUnsupportedReadingsUnavailableIndependently() {
        var snapshot = CpuTelemetrySampler.fromLoads(-1.0, 0.42);
        assertFalse(snapshot.processAvailable());
        assertTrue(snapshot.systemAvailable());
        assertEquals(0.42, snapshot.systemLoad(), 0.000001);

        var bothUnavailable = CpuTelemetrySampler.fromLoads(Double.NaN, Double.POSITIVE_INFINITY);
        assertFalse(bothUnavailable.processAvailable());
        assertFalse(bothUnavailable.systemAvailable());
    }

    @Test
    void rejectsOutOfRangeSnapshotValues() {
        assertThrows(IllegalArgumentException.class, () -> new CpuTelemetrySampler.Snapshot(1.01, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new CpuTelemetrySampler.Snapshot(0.5, -0.5));
    }
}
