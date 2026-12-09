package com.planetstudios.essentials.diagnostics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DiagnosticsExporterTest {
    @TempDir Path temp;

    @Test void exportsOnlyTheProvidedLocalDiagnosticSnapshot() throws Exception {
        PerformanceSample sample = new PerformanceSample(Instant.parse("2026-01-02T03:04:05Z"),
                144, 128L * 1024 * 1024, 1024L * 1024 * 1024,
                8L * 1024 * 1024 * 1024, 16L * 1024 * 1024 * 1024);
        DiagnosticEvent event = new DiagnosticEvent(Instant.parse("2026-01-02T03:04:06Z"),
                DiagnosticEventType.SLOW_CLIENT_TICK, 73);

        Path output = DiagnosticsExporter.export(temp, List.of(sample), List.of(event));
        assertTrue(Files.isRegularFile(output));
        assertTrue(output.startsWith(temp.resolve("planet-essentials").resolve("exports")));

        JsonObject json = JsonParser.parseString(Files.readString(output)).getAsJsonObject();
        assertEquals(7, json.get("schemaVersion").getAsInt());
        assertEquals("space-client-benchmark", json.get("exportType").getAsString());
        assertEquals(1, json.getAsJsonArray("performanceSamples").size());
        JsonObject exportedSample = json.getAsJsonArray("performanceSamples").get(0).getAsJsonObject();
        assertEquals(144, exportedSample.get("framesPerSecond").getAsInt());
        assertEquals(128L * 1024 * 1024, exportedSample.get("usedHeapBytes").getAsLong());
        assertEquals(1024L * 1024 * 1024, exportedSample.get("maxHeapBytes").getAsLong());
        assertEquals(8L * 1024 * 1024 * 1024, exportedSample.get("usedSystemMemoryBytes").getAsLong());
        assertEquals(16L * 1024 * 1024 * 1024, exportedSample.get("totalSystemMemoryBytes").getAsLong());
        assertEquals(0.5, exportedSample.get("systemMemoryUsageRatio").getAsDouble(), 0.000001);
        assertEquals(-1.0, exportedSample.get("processCpuLoad").getAsDouble());
        assertFalse(exportedSample.get("processCpuAvailable").getAsBoolean());
        assertEquals(-1.0, exportedSample.get("systemCpuLoad").getAsDouble());
        assertFalse(exportedSample.get("systemCpuAvailable").getAsBoolean());
        assertEquals(-1, exportedSample.get("networkLatencyMillis").getAsInt());
        assertFalse(exportedSample.get("networkLatencyAvailable").getAsBoolean());
        assertEquals("unavailable", exportedSample.get("gpuName").getAsString());
        assertEquals(-1.0, exportedSample.get("gpuUtilization").getAsDouble());
        assertFalse(exportedSample.get("gpuUtilizationAvailable").getAsBoolean());
        assertEquals(-1, exportedSample.get("gpuTemperatureCelsius").getAsInt());
        assertFalse(exportedSample.get("gpuTemperatureAvailable").getAsBoolean());
        assertEquals(-1L, exportedSample.get("usedGpuMemoryBytes").getAsLong());
        assertEquals(-1L, exportedSample.get("totalGpuMemoryBytes").getAsLong());
        assertFalse(exportedSample.get("gpuMemoryAvailable").getAsBoolean());
        assertEquals("SLOW_CLIENT_TICK", json.getAsJsonArray("events").get(0)
                .getAsJsonObject().get("type").getAsString());
        assertEquals(73, json.getAsJsonArray("events").get(0)
                .getAsJsonObject().get("durationMillis").getAsLong());
        assertFalse(Files.readString(output).contains("serverAddress"));
        assertFalse(Files.readString(output).contains("playerName"));
    }

    @Test void exportsFrameTimesAndEnvironmentMetadata() throws Exception {
        FrameTimeSample frame = new FrameTimeSample(12L, 16_666_667L);
        Path output = DiagnosticsExporter.exportBenchmark(temp, List.of(), List.of(frame), List.of(),
                Map.of("minecraftVersion", "1.21.11"));
        JsonObject json = JsonParser.parseString(Files.readString(output)).getAsJsonObject();
        assertEquals("1.21.11", json.getAsJsonObject("environment").get("minecraftVersion").getAsString());
        assertEquals(1, json.getAsJsonArray("frameTimeSamples").size());
        assertEquals(12L, json.getAsJsonArray("frameTimeSamples").get(0)
                .getAsJsonObject().get("frameIndex").getAsLong());
        assertEquals(16_666_667L, json.getAsJsonArray("frameTimeSamples").get(0)
                .getAsJsonObject().get("frameTimeNanos").getAsLong());
    }

    @Test void exportsEmptyHistoriesAndNeverOverwritesEarlierExports() {
        Path first = DiagnosticsExporter.export(temp, List.of(), List.of());
        Path second = DiagnosticsExporter.export(temp, List.of(), List.of());
        assertNotEquals(first, second);
        assertTrue(Files.exists(first));
        assertTrue(Files.exists(second));
    }

    @Test void rejectsNullInputs() {
        assertThrows(NullPointerException.class,
                () -> DiagnosticsExporter.export(temp, null, List.of()));
    }
}
