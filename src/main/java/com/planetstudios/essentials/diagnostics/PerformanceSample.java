package com.planetstudios.essentials.diagnostics;

import java.time.Instant;

/** One lightweight client performance observation, including best-effort hardware telemetry. */
public record PerformanceSample(Instant timestamp, int framesPerSecond,
                                long usedHeapBytes, long maxHeapBytes,
                                long usedSystemMemoryBytes, long totalSystemMemoryBytes,
                                double processCpuLoad, double systemCpuLoad,
                                int networkLatencyMillis,
                                String gpuName, double gpuUtilization, int gpuTemperatureCelsius,
                                long usedGpuMemoryBytes, long totalGpuMemoryBytes) {
    public PerformanceSample {
        if (timestamp == null) throw new NullPointerException("timestamp");
        if (framesPerSecond < 0) throw new IllegalArgumentException("framesPerSecond cannot be negative");
        if (usedHeapBytes < 0 || maxHeapBytes < 0 || usedHeapBytes > maxHeapBytes) {
            throw new IllegalArgumentException("Invalid JVM heap observation");
        }
        boolean systemMemoryUnavailable = usedSystemMemoryBytes == -1L && totalSystemMemoryBytes == -1L;
        if (!systemMemoryUnavailable && (usedSystemMemoryBytes < 0L || totalSystemMemoryBytes <= 0L
                || usedSystemMemoryBytes > totalSystemMemoryBytes)) {
            throw new IllegalArgumentException("Invalid system memory observation");
        }
        if (!validCpuLoad(processCpuLoad) || !validCpuLoad(systemCpuLoad)) {
            throw new IllegalArgumentException("CPU load must be unavailable (-1) or between 0 and 1");
        }
        if (networkLatencyMillis < -1 || networkLatencyMillis > 60_000) {
            throw new IllegalArgumentException("Network latency must be unavailable (-1) or between 0 and 60000 ms");
        }
        if (gpuName == null || gpuName.isBlank()) gpuName = "unavailable";
        if (!validGpuUtilization(gpuUtilization)) {
            throw new IllegalArgumentException("GPU utilization must be unavailable (-1) or between 0 and 1");
        }
        if (gpuTemperatureCelsius < -1 || gpuTemperatureCelsius > 150) {
            throw new IllegalArgumentException("GPU temperature must be unavailable (-1) or between 0 and 150 C");
        }
        boolean gpuMemoryUnavailable = usedGpuMemoryBytes == -1L && totalGpuMemoryBytes == -1L;
        if (!gpuMemoryUnavailable && (usedGpuMemoryBytes < 0L || totalGpuMemoryBytes <= 0L
                || usedGpuMemoryBytes > totalGpuMemoryBytes)) {
            throw new IllegalArgumentException("Invalid GPU memory observation");
        }
    }

    public PerformanceSample(Instant timestamp, int framesPerSecond,
                             long usedHeapBytes, long maxHeapBytes,
                             long usedSystemMemoryBytes, long totalSystemMemoryBytes,
                             double processCpuLoad, double systemCpuLoad, int networkLatencyMillis) {
        this(timestamp, framesPerSecond, usedHeapBytes, maxHeapBytes, usedSystemMemoryBytes, totalSystemMemoryBytes,
                processCpuLoad, systemCpuLoad, networkLatencyMillis, "unavailable", -1.0, -1, -1L, -1L);
    }

    public PerformanceSample(Instant timestamp, int framesPerSecond, long usedHeapBytes, long maxHeapBytes) {
        this(timestamp, framesPerSecond, usedHeapBytes, maxHeapBytes, -1L, -1L,
                -1.0, -1.0, -1, "unavailable", -1.0, -1, -1L, -1L);
    }

    public PerformanceSample(Instant timestamp, int framesPerSecond,
                             long usedHeapBytes, long maxHeapBytes,
                             long usedSystemMemoryBytes, long totalSystemMemoryBytes,
                             double processCpuLoad, double systemCpuLoad) {
        this(timestamp, framesPerSecond, usedHeapBytes, maxHeapBytes, usedSystemMemoryBytes, totalSystemMemoryBytes,
                processCpuLoad, systemCpuLoad, -1);
    }

    public PerformanceSample(Instant timestamp, int framesPerSecond,
                             long usedHeapBytes, long maxHeapBytes,
                             long usedSystemMemoryBytes, long totalSystemMemoryBytes) {
        this(timestamp, framesPerSecond, usedHeapBytes, maxHeapBytes, usedSystemMemoryBytes, totalSystemMemoryBytes,
                -1.0, -1.0, -1);
    }

    private static boolean validCpuLoad(double load) {
        return load == -1.0 || (Double.isFinite(load) && load >= 0.0 && load <= 1.0);
    }

    private static boolean validGpuUtilization(double load) {
        return load == -1.0 || (Double.isFinite(load) && load >= 0.0 && load <= 1.0);
    }

    public double heapUsageRatio() {
        return maxHeapBytes == 0 ? 0.0 : (double) usedHeapBytes / maxHeapBytes;
    }

    public boolean systemMemoryAvailable() { return totalSystemMemoryBytes > 0L; }
    public double systemMemoryUsageRatio() {
        return systemMemoryAvailable() ? (double) usedSystemMemoryBytes / totalSystemMemoryBytes : 0.0;
    }
    public boolean processCpuAvailable() { return processCpuLoad >= 0.0; }
    public boolean systemCpuAvailable() { return systemCpuLoad >= 0.0; }
    public boolean networkLatencyAvailable() { return networkLatencyMillis >= 0; }
    public boolean gpuUtilizationAvailable() { return gpuUtilization >= 0.0; }
    public boolean gpuTemperatureAvailable() { return gpuTemperatureCelsius >= 0; }
    public boolean gpuMemoryAvailable() { return totalGpuMemoryBytes > 0L; }
}
