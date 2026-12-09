package com.planetstudios.essentials.client;

import com.planetstudios.essentials.EssentialsRuntime;
import com.planetstudios.essentials.diagnostics.BottleneckAnalyzer;
import com.planetstudios.essentials.diagnostics.DiagnosticsExporter;
import com.planetstudios.essentials.diagnostics.FrameTimeSample;
import com.planetstudios.essentials.diagnostics.GpuTelemetrySampler;
import com.planetstudios.essentials.diagnostics.PerformanceMonitor;
import com.planetstudios.essentials.diagnostics.PerformanceSample;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.opengl.GL11;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** FPS history graph, frame-pacing analysis, performance presets, and benchmark export. */
public final class PerformanceScreen extends Screen {
    private final Screen parent;
    private String exportStatus = "Benchmark exports stay on this computer.";
    private static final int GRAPH_WIDTH = 340;
    private static final int GRAPH_HEIGHT = 104;
    private List<PerformanceSample> fpsSamples = List.of();
    private List<FrameTimeSample> frameSamples = List.of();
    private BottleneckAnalyzer.Finding finding = BottleneckAnalyzer.Finding.INSUFFICIENT_DATA;
    private double averageFps;
    private double averageFrameTime;
    private double worstFrameTime;
    private double p50;
    private double p95;
    private double p99;
    private boolean gpuRendererCaptured;

    public PerformanceScreen(Screen parent) {
        super(Component.literal("PERFORMANCE ANALYZER"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        int presetY = height - 68;
        addRenderableWidget(Button.builder(Component.literal("COMPETITIVE"), button -> applyPreset(PerformancePresetService.Preset.COMPETITIVE))
                .bounds(center - 150, presetY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BALANCED"), button -> applyPreset(PerformancePresetService.Preset.BALANCED))
                .bounds(center - 48, presetY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.literal("VISUAL"), button -> applyPreset(PerformancePresetService.Preset.VISUAL))
                .bounds(center + 54, presetY, 96, 20).build());

        addRenderableWidget(Button.builder(Component.literal("EXPORT BENCHMARK"), button -> export())
                .bounds(center - 155, height - 38, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("CLEAR HISTORY"), button -> {
            EssentialsRuntime.performance().clear();
            refreshData();
            exportStatus = "Performance history cleared.";
        }).bounds(center + 5, height - 38, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> minecraft.setScreen(parent))
                .bounds(center + 113, height - 38, 70, 20).build());
        refreshData();
    }

    @Override
    public void tick() {
        super.tick();
        refreshData();
    }

    private void refreshData() {
        PerformanceMonitor monitor = EssentialsRuntime.performance();
        fpsSamples = monitor.snapshot();
        frameSamples = monitor.frameTimeSnapshot();
        averageFps = monitor.averageFps();
        averageFrameTime = monitor.averageFrameTimeMillis();
        worstFrameTime = monitor.worstFrameTimeMillis();
        p50 = monitor.frameTimePercentileMillis(0.50);
        p95 = monitor.frameTimePercentileMillis(0.95);
        p99 = monitor.frameTimePercentileMillis(0.99);
        finding = BottleneckAnalyzer.analyze(
                fpsSamples, frameSamples, EssentialsRuntime.diagnosticEvents().snapshot());
    }

    private void applyPreset(PerformancePresetService.Preset preset) {
        PerformancePresetService.apply(minecraft, preset);
        EssentialsRuntime.config().performancePreset = preset.id();
        EssentialsRuntime.save();
        exportStatus = "Applied " + preset.id() + " preset. Review the changed vanilla options if needed.";
    }

    private void export() {
        try {
            Map<String, String> metadata = new LinkedHashMap<>();
            var client = Minecraft.getInstance();
            var config = EssentialsRuntime.config();
            metadata.put("minecraftVersion", client.getLaunchedVersion());
            metadata.put("javaVersion", System.getProperty("java.version", "unknown"));
            metadata.put("javaVm", System.getProperty("java.vm.name", "unknown"));
            metadata.put("javaVendor", System.getProperty("java.vm.vendor", "unknown"));
            metadata.put("operatingSystem", System.getProperty("os.name", "unknown"));
            metadata.put("operatingSystemVersion", System.getProperty("os.version", "unknown"));
            metadata.put("architecture", System.getProperty("os.arch", "unknown"));
            metadata.put("availableProcessors", Integer.toString(Runtime.getRuntime().availableProcessors()));
            metadata.put("gpuRenderer", GpuTelemetrySampler.rendererName());
            metadata.put("gpuTelemetryProvider", "Optional NVIDIA nvidia-smi; active renderer match required");
            metadata.put("maximumJvmHeapBytes", Long.toString(Runtime.getRuntime().maxMemory()));
            metadata.put("fabricLoaderVersion", FabricLoader.getInstance().getModContainer("fabricloader")
                    .map(container -> container.getMetadata().getVersion().getFriendlyString()).orElse("unknown"));
            metadata.put("installedModCount", Integer.toString(FabricLoader.getInstance().getAllMods().size()));
            metadata.put("installedMods", FabricLoader.getInstance().getAllMods().stream()
                    .sorted(java.util.Comparator.comparing(mod -> mod.getMetadata().getId()))
                    .map(mod -> mod.getMetadata().getId() + "@"
                            + mod.getMetadata().getVersion().getFriendlyString())
                    .collect(Collectors.joining(",")));
            metadata.put("selectedResourcePackIds", client.getResourcePackRepository().getSelectedIds()
                    .stream().sorted().collect(Collectors.joining(",")));
            for (VanillaSettingsRegistry.Entry entry : VanillaSettingsRegistry.all(client)) {
                metadata.put("vanillaOption." + entry.id(), String.valueOf(entry.option().get()));
            }
            metadata.put("spaceClient.activeProfile", config.activeProfile);
            metadata.put("spaceClient.performancePreset", config.performancePreset);
            metadata.put("spaceClient.smartChunkSchedulerEnabled", Boolean.toString(config.smartChunkSchedulerEnabled));
            metadata.put("spaceClient.automaticServerProfilesEnabled", Boolean.toString(config.automaticServerProfilesEnabled));
            metadata.put("spaceClient.resourcePackFilterCount", Integer.toString(config.resourcePackCategoryOverrides.size()));
            metadata.put("spaceClient.resourcePackFilters", config.resourcePackCategoryOverrides.entrySet().stream()
                    .map(entry -> entry.getKey() + ":textures=" + entry.getValue().textures
                            + ",sounds=" + entry.getValue().sounds + ",animations=" + entry.getValue().animations)
                    .collect(Collectors.joining(";")));

            Path file = DiagnosticsExporter.exportBenchmark(FabricLoader.getInstance().getConfigDir(),
                    EssentialsRuntime.performance().snapshot(),
                    EssentialsRuntime.performance().frameTimeSnapshot(),
                    EssentialsRuntime.diagnosticEvents().snapshot(), metadata);
            exportStatus = "Exported " + file.getFileName();
        } catch (RuntimeException exception) {
            exportStatus = "Export failed: " + exception.getMessage();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (!gpuRendererCaptured) {
            String renderer = GL11.glGetString(GL11.GL_RENDERER);
            if (renderer != null && !renderer.isBlank()) {
                GpuTelemetrySampler.setRendererName(renderer);
                gpuRendererCaptured = true;
            }
        }
        graphics.drawCenteredString(font, title, width / 2, 18, 0xFFF4FAFF);

        String summary = String.format(Locale.ROOT,
                "FPS %d  |  AVG %.1f  |  Frame time p50 %.2f ms  |  p95 %.2f ms  |  p99 %.2f ms",
                Minecraft.getInstance().getFps(), averageFps, p50, p95, p99);
        graphics.drawCenteredString(font, summary, width / 2, 38, 0xFFB9D4EC);

        PerformanceSample latest = fpsSamples.isEmpty() ? null : fpsSamples.getLast();
        String memorySummary = latest == null ? "Memory: collecting samples..."
                : "JVM HEAP " + formatMemory(latest.usedHeapBytes()) + " / " + formatMemory(latest.maxHeapBytes())
                + (latest.systemMemoryAvailable()
                ? "   |   SYSTEM RAM " + formatMemory(latest.usedSystemMemoryBytes()) + " / "
                        + formatMemory(latest.totalSystemMemoryBytes())
                : "   |   SYSTEM RAM unavailable on this platform");
        graphics.drawCenteredString(font, memorySummary, width / 2, 52, 0xFF8FAFC8);
        String cpuSummary = latest == null ? "CPU: collecting samples..."
                : "MINECRAFT CPU " + formatPercent(latest.processCpuLoad(), latest.processCpuAvailable())
                + "   |   SYSTEM CPU " + formatPercent(latest.systemCpuLoad(), latest.systemCpuAvailable());
        graphics.drawCenteredString(font, cpuSummary, width / 2, 66, 0xFF8FAFC8);

        int graphX = (width - GRAPH_WIDTH) / 2;
        int leftGraphX = (width - GRAPH_WIDTH) / 2;
        int compactWidth = (GRAPH_WIDTH - 12) / 2;
        int rightGraphX = leftGraphX + compactWidth + 12;
        drawCompactGraph(graphics, leftGraphX, 84, compactWidth, 62, "FPS HISTORY",
                "NOW " + Minecraft.getInstance().getFps() + " FPS", fpsSamples, "fps");
        drawCompactGraph(graphics, rightGraphX, 84, compactWidth, 62, "CPU LOAD",
                latest == null ? "n/a" : "GAME " + formatPercent(latest.processCpuLoad(), latest.processCpuAvailable())
                        + " / SYSTEM " + formatPercent(latest.systemCpuLoad(), latest.systemCpuAvailable()),
                fpsSamples, "cpu");
        drawCompactGraph(graphics, leftGraphX, 152, compactWidth, 62, "MEMORY",
                latest == null ? "n/a" : "HEAP " + formatPercent(latest.heapUsageRatio(), latest.maxHeapBytes() > 0)
                        + " / RAM " + formatPercent(latest.systemMemoryUsageRatio(), latest.systemMemoryAvailable()),
                fpsSamples, "memory");
        drawCompactGraph(graphics, rightGraphX, 152, compactWidth, 62, "NETWORK PING",
                latest == null || !latest.networkLatencyAvailable()
                        ? "PING n/a" : "PING " + latest.networkLatencyMillis() + " ms",
                fpsSamples, "ping");
        drawCompactGraph(graphics, leftGraphX, 220, compactWidth, 68, "FRAME TIME",
                frameSamples.isEmpty() ? "WAITING" 
                        : String.format(Locale.ROOT, "NOW %.2f ms", frameSamples.getLast().milliseconds()),
                fpsSamples, "frame");
        drawCompactGraph(graphics, rightGraphX, 220, compactWidth, 68, "GPU LOAD",
                latest == null ? "n/a" : formatGpuDetail(latest),
                fpsSamples, "gpu");

        graphics.drawCenteredString(font, String.format(Locale.ROOT,
                "FRAME TIME  p50 %.2f ms  |  p95 %.2f ms  |  p99 %.2f ms  |  WORST %.2f ms",
                p50, p95, p99, worstFrameTime), width / 2, 292, 0xFFB9D4EC);
        graphics.drawCenteredString(font, "BOTTLENECK ESTIMATE: " + finding.description(),
                width / 2, 308, 0xFFFFC98B);
        graphics.drawCenteredString(font, "PRESET: " + EssentialsRuntime.config().performancePreset.toUpperCase(Locale.ROOT),
                width / 2, 324, 0xFF8FAFC8);
        graphics.drawCenteredString(font, exportStatus, width / 2, height - 84, 0xFF8FAFC8);
        graphics.drawCenteredString(font,
                "Benchmark includes mod versions, vanilla options, resource packs, heap, FPS, frame times and events.",
                width / 2, height - 98, 0xFF8FAFC8);
    }


    private void drawCompactGraph(GuiGraphics graphics, int x, int y, int graphWidth, int graphHeight,
                                  String label, String detail, List<PerformanceSample> samples, String metric) {
        drawGraphFrame(graphics, x, y, graphWidth, graphHeight, label, detail);
        int plotTop = y + 20;
        int plotBottom = y + graphHeight - 6;
        int plotHeight = Math.max(1, plotBottom - plotTop);
        int plotWidth = graphWidth - 12;
        if ("frame".equals(metric)) {
            int count = Math.min(frameSamples.size(), plotWidth);
            int start = frameSamples.size() - count;
            for (int i = 0; i < count; i++) {
                double millis = frameSamples.get(start + i).milliseconds();
                int barHeight = (int) Math.round(Math.min(1.0, millis / 33.333) * plotHeight);
                int color = millis >= 33.333 ? 0xFFFF805F : millis >= 16.667 ? 0xFFFFC36B : 0xFF65D6A3;
                int barX = x + 6 + i;
                graphics.fill(barX, plotBottom - barHeight, barX + 1, plotBottom, color);
            }
            return;
        }
        int stride = ("cpu".equals(metric) || "memory".equals(metric) || "gpu".equals(metric)) ? 2 : 1;
        int count = Math.min(samples.size(), plotWidth / stride);
        int start = samples.size() - count;
        for (int i = 0; i < count; i++) {
            PerformanceSample sample = samples.get(start + i);
            int barX = x + 6 + i * stride;
            if ("fps".equals(metric)) {
                int value = sample.framesPerSecond();
                int barHeight = (int) Math.round(Math.min(1.0, value / 240.0) * plotHeight);
                graphics.fill(barX, plotBottom - barHeight, barX + 1, plotBottom,
                        value < 60 ? 0xFFFFA45B : 0xFF65D6A3);
            } else if ("cpu".equals(metric)) {
                if (sample.processCpuAvailable()) {
                    int barHeight = (int) Math.round(sample.processCpuLoad() * plotHeight);
                    graphics.fill(barX, plotBottom - barHeight, barX + 1, plotBottom, 0xFF56C8FF);
                }
                if (sample.systemCpuAvailable()) {
                    int barHeight = (int) Math.round(sample.systemCpuLoad() * plotHeight);
                    graphics.fill(barX + 1, plotBottom - barHeight, barX + 2, plotBottom, 0xFFB58BFF);
                }
            } else if ("memory".equals(metric)) {
                if (sample.maxHeapBytes() > 0) {
                    int barHeight = (int) Math.round(Math.min(1.0, sample.heapUsageRatio()) * plotHeight);
                    graphics.fill(barX, plotBottom - barHeight, barX + 1, plotBottom, 0xFF65D6A3);
                }
                if (sample.systemMemoryAvailable()) {
                    int barHeight = (int) Math.round(sample.systemMemoryUsageRatio() * plotHeight);
                    graphics.fill(barX + 1, plotBottom - barHeight, barX + 2, plotBottom, 0xFFFFC36B);
                }
            } else if ("ping".equals(metric) && sample.networkLatencyAvailable()) {
                int barHeight = (int) Math.round(Math.min(1.0, sample.networkLatencyMillis() / 250.0) * plotHeight);
                graphics.fill(barX, plotBottom - barHeight, barX + 1, plotBottom,
                        sample.networkLatencyMillis() >= 150 ? 0xFFFFA45B : 0xFF65D6A3);
            } else if ("gpu".equals(metric)) {
                if (sample.gpuUtilizationAvailable()) {
                    int barHeight = (int) Math.round(sample.gpuUtilization() * plotHeight);
                    graphics.fill(barX, plotBottom - barHeight, barX + 1, plotBottom, 0xFF56C8FF);
                }
                if (sample.gpuMemoryAvailable()) {
                    int barHeight = (int) Math.round(
                            Math.min(1.0, (double) sample.usedGpuMemoryBytes() / sample.totalGpuMemoryBytes()) * plotHeight);
                    graphics.fill(barX + 1, plotBottom - barHeight, barX + 2, plotBottom, 0xFFB58BFF);
                }
            }
        }
    }

    private void drawFpsGraph(GuiGraphics graphics, int x, int y, List<PerformanceSample> samples) {
        drawGraphFrame(graphics, x, y, GRAPH_WIDTH, 68, "FPS HISTORY", "CURRENT " 
                + Minecraft.getInstance().getFps() + " FPS");
        int plotHeight = 48;
        int plotWidth = GRAPH_WIDTH - 12;
        int count = Math.min(samples.size(), plotWidth);
        int start = samples.size() - count;
        for (int i = 0; i < count; i++) {
            int fps = samples.get(start + i).framesPerSecond();
            int barHeight = (int) Math.round(Math.min(1.0, fps / 240.0) * plotHeight);
            int barX = x + 6 + i;
            graphics.fill(barX, y + 61 - barHeight, barX + 1, y + 61,
                    fps < 60 ? 0xFFFFA45B : 0xFF65D6A3);
        }
    }

    private void drawCpuGraph(GuiGraphics graphics, int x, int y, List<PerformanceSample> samples) {
        drawGraphFrame(graphics, x, y, GRAPH_WIDTH, 58, "CPU LOAD",
                "MINECRAFT " + formatPercent(latestValue(samples, true), latestAvailable(samples, true))
                        + "  |  SYSTEM " + formatPercent(latestValue(samples, false), latestAvailable(samples, false)));
        int plotHeight = 38;
        int count = Math.min(samples.size(), (GRAPH_WIDTH - 12) / 2);
        int start = samples.size() - count;
        for (int i = 0; i < count; i++) {
            PerformanceSample sample = samples.get(start + i);
            int barX = x + 6 + i * 2;
            if (sample.processCpuAvailable()) {
                int height = (int) Math.round(sample.processCpuLoad() * plotHeight);
                graphics.fill(barX, y + 51 - height, barX + 1, y + 51, 0xFF56C8FF);
            }
            if (sample.systemCpuAvailable()) {
                int height = (int) Math.round(sample.systemCpuLoad() * plotHeight);
                graphics.fill(barX + 1, y + 51 - height, barX + 2, y + 51, 0xFFB58BFF);
            }
        }
    }

    private void drawMemoryGraph(GuiGraphics graphics, int x, int y, List<PerformanceSample> samples) {
        PerformanceSample latest = samples.isEmpty() ? null : samples.getLast();
        String detail = latest == null ? "HEAP n/a  |  SYSTEM RAM n/a"
                : "HEAP " + formatPercent(latest.heapUsageRatio(), latest.maxHeapBytes() > 0)
                + "  |  SYSTEM RAM " + formatPercent(latest.systemMemoryUsageRatio(), latest.systemMemoryAvailable());
        drawGraphFrame(graphics, x, y, GRAPH_WIDTH, 58, "MEMORY USAGE", detail);
        int plotHeight = 38;
        int count = Math.min(samples.size(), (GRAPH_WIDTH - 12) / 2);
        int start = samples.size() - count;
        for (int i = 0; i < count; i++) {
            PerformanceSample sample = samples.get(start + i);
            int barX = x + 6 + i * 2;
            if (sample.maxHeapBytes() > 0) {
                int height = (int) Math.round(Math.min(1.0, sample.heapUsageRatio()) * plotHeight);
                graphics.fill(barX, y + 51 - height, barX + 1, y + 51, 0xFF65D6A3);
            }
            if (sample.systemMemoryAvailable()) {
                int height = (int) Math.round(sample.systemMemoryUsageRatio() * plotHeight);
                graphics.fill(barX + 1, y + 51 - height, barX + 2, y + 51, 0xFFFFC36B);
            }
        }
    }

    private void drawNetworkGraph(GuiGraphics graphics, int x, int y, List<PerformanceSample> samples) {
        PerformanceSample latest = samples.isEmpty() ? null : samples.getLast();
        String detail = latest == null || !latest.networkLatencyAvailable()
                ? "PING n/a" : "PING " + latest.networkLatencyMillis() + " ms";
        drawGraphFrame(graphics, x, y, GRAPH_WIDTH, 44, "NETWORK LATENCY", detail);
        int plotHeight = 24;
        int count = Math.min(samples.size(), GRAPH_WIDTH - 12);
        int start = samples.size() - count;
        for (int i = 0; i < count; i++) {
            PerformanceSample sample = samples.get(start + i);
            if (!sample.networkLatencyAvailable()) continue;
            int barHeight = (int) Math.round(Math.min(1.0, sample.networkLatencyMillis() / 250.0) * plotHeight);
            int barX = x + 6 + i;
            graphics.fill(barX, y + 39 - barHeight, barX + 1, y + 39,
                    sample.networkLatencyMillis() >= 150 ? 0xFFFFA45B : 0xFF65D6A3);
        }
    }

    private void drawGraphFrame(GuiGraphics graphics, int x, int y, int width, int height,
                                String label, String detail) {
        graphics.fill(x, y, x + width, y + height, 0xDD0B1422);
        graphics.fill(x, y, x + width, y + 2, 0xFF56C8FF);
        graphics.drawString(font, label, x + 6, y + 5, 0xFFF4FAFF, false);
        graphics.drawString(font, detail, x + width - 6 - font.width(detail), y + 5, 0xFF8FAFC8, false);
        int base = y + height - 6;
        for (int line = 1; line <= 2; line++) {
            int lineY = y + 18 + line * Math.max(1, (height - 24) / 3);
            graphics.fill(x + 1, lineY, x + width - 1, lineY + 1, 0xFF29384C);
        }
        graphics.fill(x + 1, base, x + width - 1, base + 1, 0xFF29384C);
    }

    private static double latestValue(List<PerformanceSample> samples, boolean process) {
        if (samples.isEmpty()) return -1.0;
        PerformanceSample sample = samples.getLast();
        return process ? sample.processCpuLoad() : sample.systemCpuLoad();
    }

    private static boolean latestAvailable(List<PerformanceSample> samples, boolean process) {
        if (samples.isEmpty()) return false;
        PerformanceSample sample = samples.getLast();
        return process ? sample.processCpuAvailable() : sample.systemCpuAvailable();
    }

    private static String formatPercent(double load, boolean available) {
        return available ? String.format(Locale.ROOT, "%.0f%%", load * 100.0) : "n/a";
    }

    private static String formatGpuDetail(PerformanceSample sample) {
        String utilization = formatPercent(sample.gpuUtilization(), sample.gpuUtilizationAvailable());
        String temperature = sample.gpuTemperatureAvailable()
                ? sample.gpuTemperatureCelsius() + "C" : "n/a";
        String memory = sample.gpuMemoryAvailable()
                ? String.format(Locale.ROOT, "%.1f/%.1fG",
                        sample.usedGpuMemoryBytes() / (1024.0 * 1024.0 * 1024.0),
                        sample.totalGpuMemoryBytes() / (1024.0 * 1024.0 * 1024.0))
                : "VRAM n/a";
        return utilization + " " + temperature + " " + memory;
    }

    private static String formatMemory(long bytes) {
        if (bytes < 0L) return "n/a";
        double gib = bytes / (1024.0 * 1024.0 * 1024.0);
        return String.format(Locale.ROOT, "%.1f GiB", gib);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
