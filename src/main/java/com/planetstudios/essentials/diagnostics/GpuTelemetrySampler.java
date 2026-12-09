package com.planetstudios.essentials.diagnostics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Optional NVIDIA telemetry through the installed nvidia-smi utility.
 * Polling is asynchronous, bounded by a process timeout, and accepted only when
 * the reported NVIDIA adapter matches Minecraft's active OpenGL renderer.
 */
public final class GpuTelemetrySampler {
    private static final long POLL_INTERVAL_SECONDS = 2L;
    private static final long FAILURE_RETRY_NANOS = TimeUnit.SECONDS.toNanos(15L);
    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Planet Essentials GPU telemetry");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile Snapshot latest = Snapshot.unavailable();
    private static volatile String rendererName = "";
    private static volatile Process activeProcess;
    private static volatile long retryAfterNanos;
    private static volatile boolean stopped;

    static {
        EXECUTOR.scheduleWithFixedDelay(GpuTelemetrySampler::pollSafely,
                0L, POLL_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private GpuTelemetrySampler() {}

    /** Must be called from the render thread with the current GL context. */
    public static void setRendererName(String name) {
        String normalized = name == null ? "" : name.trim();
        if (!normalized.equals(rendererName)) {
            rendererName = normalized;
            latest = Snapshot.unavailable();
            retryAfterNanos = 0L;
        }
    }

    public static String rendererName() {
        return rendererName.isBlank() ? "unavailable" : rendererName;
    }

    public static Snapshot current() {
        return latest;
    }

    public static void shutdown() {
        stopped = true;
        Process process = activeProcess;
        if (process != null && process.isAlive()) process.destroyForcibly();
        EXECUTOR.shutdownNow();
        latest = Snapshot.unavailable();
    }

    private static void pollSafely() {
        if (stopped || rendererName.isBlank() || System.nanoTime() < retryAfterNanos) return;
        try {
            Snapshot snapshot = queryNvidiaSmi(rendererName);
            latest = snapshot;
            retryAfterNanos = snapshot.available() ? 0L : System.nanoTime() + FAILURE_RETRY_NANOS;
        } catch (RuntimeException exception) {
            latest = Snapshot.unavailable();
            retryAfterNanos = System.nanoTime() + FAILURE_RETRY_NANOS;
        }
    }

    static Snapshot queryNvidiaSmi(String activeRenderer) {
        for (String executable : executableCandidates()) {
            Process process = null;
            try {
                process = new ProcessBuilder(executable,
                        "--query-gpu=name,utilization.gpu,temperature.gpu,memory.used,memory.total",
                        "--format=csv,noheader,nounits")
                        .redirectErrorStream(true).start();
                activeProcess = process;
                if (!process.waitFor(900L, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(100L, TimeUnit.MILLISECONDS);
                    continue;
                }
                String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (process.exitValue() != 0) continue;
                return fromCsv(output, activeRenderer);
            } catch (IOException ignored) {
                // Try the next known executable location.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Snapshot.unavailable();
            } finally {
                activeProcess = null;
                if (process != null && process.isAlive()) process.destroyForcibly();
            }
        }
        return Snapshot.unavailable();
    }

    static Snapshot fromCsv(String csv, String activeRenderer) {
        if (csv == null || activeRenderer == null || activeRenderer.isBlank()) return Snapshot.unavailable();
        List<Snapshot> matches = new ArrayList<>();
        for (String line : csv.split("\\R")) {
            String[] columns = line.split(",", -1);
            if (columns.length != 5) continue;
            String name = columns[0].trim();
            if (name.isEmpty() || !matchesRenderer(activeRenderer, name)) continue;
            double utilization = parsePercent(columns[1]);
            int temperature = parseTemperature(columns[2]);
            long usedMemory = parseMemoryBytes(columns[3]);
            long totalMemory = parseMemoryBytes(columns[4]);
            if (usedMemory < 0L || totalMemory <= 0L || usedMemory > totalMemory) {
                usedMemory = -1L;
                totalMemory = -1L;
            }
            matches.add(new Snapshot(name, utilization, temperature, usedMemory, totalMemory));
        }
        // Identical adapter names are ambiguous. Never silently report the wrong GPU.
        return matches.size() == 1 ? matches.getFirst() : Snapshot.unavailable();
    }

    private static boolean matchesRenderer(String renderer, String adapter) {
        String left = normalizeIdentity(renderer);
        String right = normalizeIdentity(adapter);
        return !left.isEmpty() && !right.isEmpty() && (left.contains(right) || right.contains(left));
    }

    private static String normalizeIdentity(String value) {
        String withoutBackendSuffix = value.split("/", 2)[0].toLowerCase(Locale.ROOT);
        return withoutBackendSuffix.replaceAll("[^a-z0-9]", "");
    }

    private static double parsePercent(String value) {
        try {
            double percent = Double.parseDouble(value.trim());
            return Double.isFinite(percent) && percent >= 0.0 && percent <= 100.0
                    ? percent / 100.0 : -1.0;
        } catch (NumberFormatException ignored) {
            return -1.0;
        }
    }

    private static int parseTemperature(String value) {
        try {
            int temperature = Integer.parseInt(value.trim());
            return temperature >= 0 && temperature <= 150 ? temperature : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long parseMemoryBytes(String value) {
        try {
            long mebibytes = Long.parseLong(value.trim());
            return mebibytes < 0L ? -1L : Math.multiplyExact(mebibytes, 1024L * 1024L);
        } catch (NumberFormatException | ArithmeticException ignored) {
            return -1L;
        }
    }

    private static List<String> executableCandidates() {
        List<String> candidates = new ArrayList<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            for (String variable : List.of("ProgramW6432", "ProgramFiles", "ProgramFiles(x86)")) {
                String root = System.getenv(variable);
                if (root != null && !root.isBlank()) {
                    String candidate = Path.of(root, "NVIDIA Corporation", "NVSMI", "nvidia-smi.exe").toString();
                    if (Files.isRegularFile(Path.of(candidate))) candidates.add(candidate);
                }
            }
            candidates.add("nvidia-smi.exe");
        } else {
            for (String candidate : List.of("/usr/bin/nvidia-smi", "/usr/local/bin/nvidia-smi", "/bin/nvidia-smi")) {
                if (Files.isExecutable(Path.of(candidate))) candidates.add(candidate);
            }
            candidates.add("nvidia-smi");
        }
        return List.copyOf(candidates);
    }

    public record Snapshot(String name, double utilization, int temperatureCelsius,
                           long usedMemoryBytes, long totalMemoryBytes) {
        public Snapshot {
            if (name == null || name.isBlank()) name = "unavailable";
            if (utilization != -1.0 && (!Double.isFinite(utilization) || utilization < 0.0 || utilization > 1.0)) {
                throw new IllegalArgumentException("GPU utilization must be unavailable (-1) or between 0 and 1");
            }
            if (temperatureCelsius < -1 || temperatureCelsius > 150) {
                throw new IllegalArgumentException("GPU temperature must be unavailable (-1) or between 0 and 150 C");
            }
            boolean unavailable = usedMemoryBytes == -1L && totalMemoryBytes == -1L;
            if (!unavailable && (usedMemoryBytes < 0L || totalMemoryBytes <= 0L || usedMemoryBytes > totalMemoryBytes)) {
                throw new IllegalArgumentException("Invalid GPU memory observation");
            }
        }

        public boolean available() {
            return utilizationAvailable() || temperatureAvailable() || memoryAvailable();
        }
        public boolean utilizationAvailable() { return utilization >= 0.0; }
        public boolean temperatureAvailable() { return temperatureCelsius >= 0; }
        public boolean memoryAvailable() { return totalMemoryBytes > 0L; }
        public static Snapshot unavailable() {
            return new Snapshot("unavailable", -1.0, -1, -1L, -1L);
        }
    }
}
