package com.planetstudios.essentials.client;

import java.awt.Desktop;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Local screenshot browser. It never uploads, edits, or deletes screenshot files. */
public final class ScreenshotManagerScreen extends Screen {
    private static final int PAGE_SIZE = 7;
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final Screen parent;
    private EditBox search;
    private ScreenshotIndex.SortOrder sortOrder = ScreenshotIndex.SortOrder.NEWEST;
    private List<ScreenshotIndex.Entry> matches = List.of();
    private final List<AbstractWidget> rowWidgets = new ArrayList<>();
    private int page;
    private String status = "Screenshots stay local. Open a file or its folder without modifying it.";

    public ScreenshotManagerScreen(Screen parent) {
        super(Component.literal("SCREENSHOT MANAGER"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        search = new EditBox(font, center - 180, 42, 360, 20, Component.literal("Search screenshots"));
        search.setHint(Component.literal("Search filename..."));
        search.setMaxLength(100);
        search.setResponder(value -> {
            page = 0;
            rebuildRows();
        });
        addRenderableWidget(search);

        addRenderableWidget(Button.builder(sortLabel(), button -> {
            sortOrder = sortOrder.next();
            rebuildRows();
            status = "Sorted by " + sortOrder.name().toLowerCase(Locale.ROOT) + ".";
            button.setMessage(sortLabel());
        }).bounds(center - 180, 68, 156, 20).build());
        addRenderableWidget(Button.builder(Component.literal("OPEN SCREENSHOTS FOLDER"), button -> openFolder())
                .bounds(center - 16, 68, 196, 20).build());

        rebuildRows();
        addRenderableWidget(Button.builder(Component.literal("PREVIOUS"), button -> {
            page = Math.max(0, page - 1);
            rebuildRows();
        }).bounds(center - 150, height - 36, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("NEXT"), button -> {
            if ((page + 1) * PAGE_SIZE < matches.size()) page++;
            rebuildRows();
        }).bounds(center + 60, height - 36, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> minecraft.setScreen(parent))
                .bounds(center - 45, height - 36, 90, 20).build());
    }

    private Component sortLabel() {
        return Component.literal("SORT: " + sortOrder.name());
    }

    private Path screenshotsDirectory() {
        return minecraft.gameDirectory.toPath().resolve("screenshots");
    }

    private void rebuildRows() {
        String query = search == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
        try {
            matches = ScreenshotIndex.sort(ScreenshotIndex.scan(screenshotsDirectory()).stream()
                    .filter(entry -> query.isEmpty()
                            || entry.fileName().toLowerCase(Locale.ROOT).contains(query))
                    .toList(), sortOrder);
        } catch (RuntimeException exception) {
            matches = List.of();
            status = exception.getMessage();
        }

        for (AbstractWidget widget : rowWidgets) removeWidget(widget);
        rowWidgets.clear();
        int start = page * PAGE_SIZE;
        int end = Math.min(matches.size(), start + PAGE_SIZE);
        int y = 108;
        for (int i = start; i < end; i++) {
            ScreenshotIndex.Entry entry = matches.get(i);
            Button open = Button.builder(Component.literal("OPEN"), ignored -> openScreenshot(entry))
                    .bounds(width / 2 + 108, y + 5, 72, 20).build();
            rowWidgets.add(open);
            addRenderableWidget(open);
            y += 38;
        }
    }

    private void openScreenshot(ScreenshotIndex.Entry entry) {
        try {
            if (Files.isRegularFile(entry.path())) {
                openLocalPath(entry.path());
                status = "Opened " + entry.fileName() + ".";
            } else {
                status = "That screenshot is no longer available.";
                rebuildRows();
            }
        } catch (IOException | RuntimeException exception) {
            status = "Could not open screenshot: " + exception.getMessage();
        }
    }

    private static void openLocalPath(Path path) throws IOException {
        if (!Desktop.isDesktopSupported()) {
            throw new IOException("Desktop file opening is unavailable on this system.");
        }
        Desktop.getDesktop().open(path.toFile());
    }

    private void openFolder() {
        try {
            Path directory = screenshotsDirectory();
            Files.createDirectories(directory);
            openLocalPath(directory);
            status = "Opened the screenshots folder.";
        } catch (IOException | RuntimeException exception) {
            status = "Could not open screenshots folder: " + exception.getMessage();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xE9080D17);
        int panelWidth = Math.min(620, width - 28);
        int left = (width - panelWidth) / 2;
        graphics.fill(left, 18, left + panelWidth, height - 18, 0xF0111A29);
        graphics.fill(left, 18, left + panelWidth, 21, 0xFF56C8FF);
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(font, title, width / 2, 26, 0xFFF2F7FF);
        graphics.drawCenteredString(font, matches.size() + " screenshots found  |  local files only",
                width / 2, 94, 0xFF91A5BD);
        int start = page * PAGE_SIZE;
        int end = Math.min(matches.size(), start + PAGE_SIZE);
        int y = 108;
        for (int i = start; i < end; i++) {
            ScreenshotIndex.Entry entry = matches.get(i);
            graphics.fill(width / 2 - 184, y, width / 2 + 184, y + 34, 0xDD111B2B);
            graphics.fill(width / 2 - 184, y, width / 2 - 181, y + 34, 0xFF56C8FF);
            String name = font.plainSubstrByWidth(entry.fileName(), 270);
            graphics.drawString(font, name, width / 2 - 174, y + 4, 0xFFF2F7FF, false);
            String details = DATE_FORMAT.format(Instant.ofEpochMilli(entry.modifiedAtMillis()))
                    + "  |  " + String.format(Locale.ROOT, "%.1f MB", entry.sizeBytes() / (1024.0 * 1024.0));
            graphics.drawString(font, font.plainSubstrByWidth(details, 270),
                    width / 2 - 174, y + 18, 0xFF91A5BD, false);
            y += 38;
        }
        if (matches.isEmpty()) {
            graphics.drawCenteredString(font, "No screenshots match this search.",
                    width / 2, 180, 0xFF91A5BD);
        }
        graphics.drawCenteredString(font, status, width / 2, height - 62, 0xFF91A5BD);
        graphics.drawCenteredString(font, "Page " + (page + 1) + " / "
                        + Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE),
                width / 2, height - 50, 0xFF91A5BD);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
