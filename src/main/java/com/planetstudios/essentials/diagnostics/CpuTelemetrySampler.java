package com.planetstudios.essentials.diagnostics;

import java.lang.management.ManagementFactory;

/** Low-frequency best-effort CPU load sampler. Each unavailable reading remains explicitly unavailable. */
final class CpuTelemetrySampler {
    private static final long SAMPLE_INTERVAL_NANOS = 1_000_000_000L;
    private static final java.lang.management.OperatingSystemMXBean OS_BEAN =
            ManagementFactory.getOperatingSystemMXBean();

    private static long lastSampleNanos;
    private static Snapshot lastSnapshot = Snapshot.unavailable();

    private CpuTelemetrySampler() {}

    static synchronized Snapshot current() {
        long now = System.nanoTime();
        if (lastSampleNanos != 0L && now - lastSampleNanos < SAMPLE_INTERVAL_NANOS) {
            return lastSnapshot;
        }
        lastSampleNanos = now;
        if (OS_BEAN instanceof com.sun.management.OperatingSystemMXBean bean) {
            lastSnapshot = fromLoads(bean.getProcessCpuLoad(), bean.getCpuLoad());
        } else {
            lastSnapshot = Snapshot.unavailable();
        }
        return lastSnapshot;
    }

    static Snapshot fromLoads(double processLoad, double systemLoad) {
        return new Snapshot(normalize(processLoad), normalize(systemLoad));
    }

    private static double normalize(double load) {
        return Double.isFinite(load) && load >= 0.0 && load <= 1.0 ? load : -1.0;
    }

    record Snapshot(double processLoad, double systemLoad) {
        Snapshot {
            if (!valid(processLoad) || !valid(systemLoad)) {
                throw new IllegalArgumentException("CPU load must be unavailable (-1) or between 0 and 1");
            }
        }

        private static boolean valid(double load) {
            return load == -1.0 || (Double.isFinite(load) && load >= 0.0 && load <= 1.0);
        }

        static Snapshot unavailable() {
            return new Snapshot(-1.0, -1.0);
        }

        boolean processAvailable() {
            return processLoad >= 0.0;
        }

        boolean systemAvailable() {
            return systemLoad >= 0.0;
        }
    }
}
