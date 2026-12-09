package com.planetstudios.essentials.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Read-only snapshot of world and player information available to the local client. */
public final class WorldInfoScreen extends Screen {
    private static final int ACCENT = 0xFF56C8FF;
    private final Screen parent;
    private String status = "World information is read-only and comes from the current client world.";

    public WorldInfoScreen(Screen parent) {
        super(Component.literal("WORLD INFO"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        addRenderableWidget(Button.builder(Component.literal("COPY REPORT"), button -> {
            minecraft.keyboardHandler.setClipboard(String.join("\n", infoLines()));
            status = "World information copied to clipboard.";
        }).bounds(center - 112, height - 38, 108, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> minecraft.setScreen(parent))
                .bounds(center + 4, height - 38, 108, 20).build());
    }

    private List<String> infoLines() {
        List<String> lines = new ArrayList<>();
        if (minecraft.level == null || minecraft.player == null) {
            lines.add("World: not loaded");
            lines.add("Join a singleplayer or multiplayer world to view live information.");
            return List.copyOf(lines);
        }

        BlockPos block = minecraft.player.blockPosition();
        String dimension = minecraft.level.dimension().identifier().toString();
        long timeOfDay = Math.floorMod(minecraft.level.getDayTime(), 24_000L);
        int hour = (int) ((timeOfDay / 1_000L + 6L) % 24L);
        int minute = (int) ((timeOfDay % 1_000L) * 60L / 1_000L);
        String clock = String.format(Locale.ROOT, "%02d:%02d", hour, minute);
        var server = minecraft.getCurrentServer();

        lines.add("Dimension: " + dimension);
        lines.add(String.format(Locale.ROOT, "Position: %.2f, %.2f, %.2f",
                minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ()));
        lines.add("Block: " + block.getX() + ", " + block.getY() + ", " + block.getZ());
        lines.add("Chunk: " + Math.floorDiv(block.getX(), 16) + ", " + Math.floorDiv(block.getZ(), 16));
        lines.add("Facing: " + facing(minecraft.player.getYRot()));
        lines.add("In-game time: " + clock + " (" + timeOfDay + " ticks into the day)");
        lines.add("Connection: " + (server == null ? "Singleplayer / local world" : server.name));
        lines.add("Seed: not displayed; it may not be available to the client.");
        return List.copyOf(lines);
    }

    private static String facing(float yaw) {
        int quadrant = Math.floorMod(Math.round(yaw / 90.0f), 4);
        return switch (quadrant) {
            case 0 -> "SOUTH";
            case 1 -> "WEST";
            case 2 -> "NORTH";
            default -> "EAST";
        };
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xE9080D17);
        int panelWidth = Math.min(620, width - 28);
        int left = (width - panelWidth) / 2;
        graphics.fill(left, 18, left + panelWidth, height - 18, 0xF0111A29);
        graphics.fill(left, 18, left + panelWidth, 21, ACCENT);
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(font, title, width / 2, 28, 0xFFF2F7FF);
        graphics.drawCenteredString(font, "CURRENT CLIENT WORLD SNAPSHOT",
                width / 2, 48, 0xFF91A5BD);
        int y = 88;
        for (String line : infoLines()) {
            graphics.drawString(font, font.plainSubstrByWidth(line, panelWidth - 40),
                    left + 20, y, 0xFFD8E5F2, false);
            y += 24;
        }
        graphics.drawCenteredString(font, status, width / 2, height - 58, 0xFF91A5BD);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
