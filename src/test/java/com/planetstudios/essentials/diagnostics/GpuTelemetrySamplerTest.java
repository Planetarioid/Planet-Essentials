package com.planetstudios.essentials.diagnostics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GpuTelemetrySamplerTest {
    @Test
    void parsesOnlyTheAdapterUsedByMinecraft() {
        String rows = """
                NVIDIA GeForce RTX 5070 Ti, 67, 61, 8123, 16303
                NVIDIA GeForce RTX 4080, 12, 44, 1024, 16376
                """;
        var sample = GpuTelemetrySampler.fromCsv(
                rows, "NVIDIA GeForce RTX 5070 Ti/PCIe/SSE2");

        assertEquals("NVIDIA GeForce RTX 5070 Ti", sample.name());
        assertEquals(0.67, sample.utilization(), 0.000001);
        assertEquals(61, sample.temperatureCelsius());
        assertTrue(sample.memoryAvailable());
        assertEquals(8123L * 1024L * 1024L, sample.usedMemoryBytes());
    }

    @Test
    void refusesToGuessWhenRendererDoesNotMatchOrNamesAreAmbiguous() {
        String row = "NVIDIA GeForce RTX 5070 Ti, 67, 61, 8123, 16303";
        assertFalse(GpuTelemetrySampler.fromCsv(row, "Intel UHD Graphics").available());

        String duplicates = row + System.lineSeparator() + row;
        assertFalse(GpuTelemetrySampler.fromCsv(
                duplicates, "NVIDIA GeForce RTX 5070 Ti").available());
    }

    @Test
    void keepsUnavailableDriverFieldsUnavailableIndependently() {
        var sample = GpuTelemetrySampler.fromCsv(
                "NVIDIA GeForce RTX 5070 Ti, [N/A], [N/A], 4096, 16384",
                "NVIDIA GeForce RTX 5070 Ti");
        assertFalse(sample.utilizationAvailable());
        assertFalse(sample.temperatureAvailable());
        assertTrue(sample.memoryAvailable());
        assertEquals(-1.0, sample.utilization());
        assertEquals(-1, sample.temperatureCelsius());
    }

    @Test
    void malformedAndOutOfRangeRowsRemainUnavailable() {
        assertFalse(GpuTelemetrySampler.fromCsv(
                "NVIDIA GeForce RTX 5070 Ti, 150, 61, 100, 16303",
                "NVIDIA GeForce RTX 5070 Ti").utilizationAvailable());
        assertFalse(GpuTelemetrySampler.fromCsv(
                "not a valid row", "NVIDIA GeForce RTX 5070 Ti").available());
    }
}
