package com.planetstudios.essentials.diagnostics;

import java.time.Instant;

/** One lightweight client performance observation, including JVM heap and best-effort system RAM. */
public record PerformanceSample(Instant timestamp, int framesPerSecond,
                                long usedHeapBytes, long maxHeapBytes,
                                long usedSystemMemoryBytes, long totalSystemMemoryBytes) {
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
    }

    /** Source-compatible constructor for callers that only have JVM heap data. */
    public PerformanceSample(Instant timestamp, int framesPerSecond,
                             long usedHeapBytes, long maxHeapBytes) {
        this(timestamp, framesPerSecond, usedHeapBytes, maxHeapBytes, -1L, -1L);
    }

    public double heapUsageRatio() {
        return maxHeapBytes == 0 ? 0.0 : (double) usedHeapBytes / maxHeapBytes;
    }

    public boolean systemMemoryAvailable() {
        return totalSystemMemoryBytes > 0L;
    }

    public double systemMemoryUsageRatio() {
        return systemMemoryAvailable() ? (double) usedSystemMemoryBytes / totalSystemMemoryBytes : 0.0;
    }
}
