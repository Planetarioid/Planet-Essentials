package com.planetstudios.essentials.diagnostics;

import java.lang.management.ManagementFactory;

/** Low-frequency, best-effort physical memory sampler. Unsupported platforms report unavailable values. */
final class SystemMemorySampler {
    private static final long SAMPLE_INTERVAL_NANOS = 1_000_000_000L;
    private static final java.lang.management.OperatingSystemMXBean OS_BEAN =
            ManagementFactory.getOperatingSystemMXBean();

    private static long lastSampleNanos;
    private static Snapshot lastSnapshot = Snapshot.unavailable();

    private SystemMemorySampler() {}

    static synchronized Snapshot current() {
        long now = System.nanoTime();
        if (lastSampleNanos != 0L && now - lastSampleNanos < SAMPLE_INTERVAL_NANOS) {
            return lastSnapshot;
        }
        lastSampleNanos = now;
        if (OS_BEAN instanceof com.sun.management.OperatingSystemMXBean bean) {
            lastSnapshot = fromBytes(bean.getTotalMemorySize(), bean.getFreeMemorySize());
        } else {
            lastSnapshot = Snapshot.unavailable();
        }
        return lastSnapshot;
    }

    static Snapshot fromBytes(long totalBytes, long freeBytes) {
        if (totalBytes <= 0L || freeBytes < 0L || freeBytes > totalBytes) {
            return Snapshot.unavailable();
        }
        return new Snapshot(totalBytes - freeBytes, totalBytes);
    }

    record Snapshot(long usedBytes, long totalBytes) {
        Snapshot {
            boolean unavailable = usedBytes == -1L && totalBytes == -1L;
            if (!unavailable && (usedBytes < 0L || totalBytes <= 0L || usedBytes > totalBytes)) {
                throw new IllegalArgumentException("Invalid system memory snapshot");
            }
        }

        static Snapshot unavailable() {
            return new Snapshot(-1L, -1L);
        }

        boolean available() {
            return totalBytes > 0L;
        }

        double usageRatio() {
            return available() ? (double) usedBytes / totalBytes : 0.0;
        }
    }
}
