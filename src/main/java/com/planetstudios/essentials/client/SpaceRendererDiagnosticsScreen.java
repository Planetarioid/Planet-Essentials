package com.planetstudios.essentials.client;

import com.planetstudios.essentials.rendering.space.SpaceRendererCaptureRuntime;
import com.planetstudios.essentials.rendering.space.SpaceRendererDrawPlan;
import com.planetstudios.essentials.rendering.space.SpaceRendererFrameSnapshot;
import com.planetstudios.essentials.rendering.space.SpaceRendererRenderGroupBridge;
import com.planetstudios.essentials.rendering.space.SpaceRendererVanillaPassSnapshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Read-only live status view for Space Renderer frame capture and native-group preflight. */
public final class SpaceRendererDiagnosticsScreen extends Screen {
    private static final int ACCENT = 0xFF56C8FF;
    private final Screen parent;
    private String status = "Read-only diagnostics. Vanilla rendering remains authoritative by default.";

    public SpaceRendererDiagnosticsScreen(Screen parent) {
        super(Component.literal("SPACE RENDERER DIAGNOSTICS"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        addRenderableWidget(Button.builder(Component.literal("COPY REPORT"), button -> {
            minecraft.keyboardHandler.setClipboard(String.join("\n", diagnosticLines()));
            status = "Renderer diagnostics copied to clipboard.";
        }).bounds(center - 112, height - 38, 108, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> minecraft.setScreen(parent))
                .bounds(center + 4, height - 38, 108, 20).build());
    }

    private List<String> diagnosticLines() {
        SpaceRendererFrameSnapshot frame = SpaceRendererCaptureRuntime.currentFrameSnapshot();
        SpaceRendererDrawPlan plan = SpaceRendererCaptureRuntime.currentDrawPlan();
        SpaceRendererRenderGroupBridge.Preflight preflight = SpaceRendererRenderGroupBridge.lastPreflight();
        var attempt = SpaceRendererRenderGroupBridge.lastSubmissionAttempt();

        List<String> lines = new ArrayList<>();
        lines.add("Experimental replacement: "
                + (Boolean.getBoolean(SpaceRendererRenderGroupBridge.EXPERIMENTAL_REPLACEMENT_PROPERTY)
                ? "ENABLED" : "DISABLED") + " (developer JVM property)");
        lines.add("Visible frame: #" + frame.sequence() + " | resolved " + frame.resolvedDraws()
                + " / required " + frame.requiredDraws() + " | missing meshes " + frame.missingMeshes()
                + " | complete " + frame.isComplete());
        lines.add("Draw plan: frame #" + plan.frameSequence() + " | draws " + plan.drawCount()
                + " | ready " + plan.isReady());
        lines.add("GPU cache: " + SpaceRendererCaptureRuntime.gpuMeshCount() + " meshes | "
                + formatBytes(SpaceRendererCaptureRuntime.gpuBytes()));
        lines.add("Upload queue: " + SpaceRendererCaptureRuntime.pendingUploadCount() + " requests | "
                + formatBytes(SpaceRendererCaptureRuntime.pendingUploadBytes()));
        lines.add("Deferred CPU builds: " + SpaceRendererCaptureRuntime.pendingCpuBuildCount()
                + " requests | " + formatBytes(SpaceRendererCaptureRuntime.pendingCpuBuildBytes()));
        lines.add("Rejected mesh builds: " + SpaceRendererCaptureRuntime.rejectedMeshBuildCount()
                + " | rejected uploads: " + SpaceRendererCaptureRuntime.rejectedUploadCount()
                + " | failed GPU uploads: " + SpaceRendererCaptureRuntime.failedGpuUploadCount());
        lines.add("Native-group preflight: " + preflight.fallbackReason()
                + " | frame #" + preflight.frameSequence() + " | draws " + preflight.plannedDraws()
                + " | snapshot validated " + preflight.snapshotValidated());
        lines.add("Captured resources missing: " + (preflight.missingResources().isEmpty()
                ? "none" : String.join(", ", new TreeSet<>(preflight.missingResources()))));
        lines.add("Pipeline differences: " + formatPipelineDifferences(preflight));
        lines.add("Last submission: " + (attempt == null ? "not attempted"
                : attempt.state() + " | submitted draws " + attempt.submittedDraws()
                        + " | vanilla fallback safe " + attempt.vanillaFallbackSafe()));
        if (attempt != null && attempt.failureMessage() != null) {
            lines.add("Last submission failure: " + attempt.failureType() + " | " + attempt.failureMessage());
        }
        lines.add("Parity status: captured-state match is not full visual parity; in-game verification is still required.");
        return List.copyOf(lines);
    }

    private static String formatPipelineDifferences(SpaceRendererRenderGroupBridge.Preflight preflight) {
        if (preflight.pipelineDifferences().isEmpty()) return "none";
        return String.join("; ", preflight.pipelineDifferences().entrySet().stream()
                .map(entry -> entry.getKey() + ": " + String.join(", ", entry.getValue()))
                .toList());
    }

    private static String formatBytes(long bytes) {
        if (bytes < 0L) return "n/a";
        return String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024.0));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xE9080D17);
        int panelWidth = Math.min(760, width - 28);
        int left = (width - panelWidth) / 2;
        graphics.fill(left, 18, left + panelWidth, height - 18, 0xF0111A29);
        graphics.fill(left, 18, left + panelWidth, 21, ACCENT);
        graphics.drawCenteredString(font, title, width / 2, 30, 0xFFF2F7FF);
        graphics.drawCenteredString(font, "LIVE READINESS, FALLBACK, AND GPU RESOURCE STATUS",
                width / 2, 46, 0xFF91A5BD);
        List<String> lines = diagnosticLines();
        int y = 72;
        int maxWidth = panelWidth - 36;
        for (int i = 0; i < lines.size(); i++) {
            String line = font.plainSubstrByWidth(lines.get(i), maxWidth);
            int color = i == 0 && Boolean.getBoolean(
                    SpaceRendererRenderGroupBridge.EXPERIMENTAL_REPLACEMENT_PROPERTY)
                    ? 0xFFFFC36B : (i == 6 ? 0xFF56C8FF : 0xFFD8E5F2);
            graphics.drawString(font, line, left + 18, y, color, false);
            y += 19;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, status, width / 2, height - 58, 0xFF91A5BD);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
