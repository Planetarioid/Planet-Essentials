package com.planetstudios.essentials.client;

import com.planetstudios.essentials.EssentialsRuntime;
import com.planetstudios.essentials.config.Waypoint;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Local waypoint list with dimension-aware distances. No teleport actions are provided. */
public final class WaypointManagerScreen extends Screen {
    private static final int PAGE_SIZE = 6;
    private final Screen parent;
    private EditBox nameField;
    private EditBox searchField;
    private List<Map.Entry<String, Waypoint>> matches = List.of();
    private final List<AbstractWidget> rowWidgets = new ArrayList<>();
    private int page;
    private String status = "Waypoints are local notes. They do not teleport or change server state.";

    public WaypointManagerScreen(Screen parent) {
        super(Component.literal("WAYPOINT MANAGER"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        nameField = new EditBox(font, center - 190, 42, 260, 20, Component.literal("Waypoint name"));
        nameField.setHint(Component.literal("Name this location..."));
        nameField.setMaxLength(32);
        addRenderableWidget(nameField);
        addRenderableWidget(Button.builder(Component.literal("SAVE CURRENT LOCATION"), button -> saveCurrent())
                .bounds(center + 76, 42, 114, 20).build());

        searchField = new EditBox(font, center - 190, 68, 380, 20, Component.literal("Search waypoints"));
        searchField.setHint(Component.literal("Search names or dimensions..."));
        searchField.setMaxLength(100);
        searchField.setResponder(value -> {
            page = 0;
            rebuildRows();
        });
        addRenderableWidget(searchField);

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

    private void saveCurrent() {
        if (minecraft.player == null || minecraft.level == null) {
            status = "Join a world before saving a waypoint.";
            return;
        }
        String name = nameField.getValue().trim();
        if (!name.matches("[A-Za-z0-9 _-]{1,32}")) {
            status = "Use 1-32 letters, numbers, spaces, underscores, or hyphens.";
            return;
        }
        var waypoints = EssentialsRuntime.config().waypoints;
        if (waypoints.containsKey(name)) {
            status = "A waypoint with that name already exists.";
            return;
        }
        var position = minecraft.player.blockPosition();
        String dimension = minecraft.level.dimension().identifier().toString();
        waypoints.put(name, new Waypoint(dimension, position.getX(), position.getY(), position.getZ()));
        EssentialsRuntime.save();
        nameField.setValue("");
        page = 0;
        rebuildRows();
        status = "Saved " + name + " at " + position.getX() + ", " + position.getY() + ", " + position.getZ() + ".";
    }

    private void delete(String name) {
        EssentialsRuntime.config().waypoints.remove(name);
        EssentialsRuntime.save();
        rebuildRows();
        status = "Deleted waypoint " + name + ".";
    }

    private void rebuildRows() {
        String query = searchField == null ? "" : searchField.getValue().trim().toLowerCase(Locale.ROOT);
        TreeMap<String, Waypoint> sorted = new TreeMap<>(EssentialsRuntime.config().waypoints);
        matches = sorted.entrySet().stream()
                .filter(entry -> query.isEmpty()
                        || entry.getKey().toLowerCase(Locale.ROOT).contains(query)
                        || entry.getValue().dimension.toLowerCase(Locale.ROOT).contains(query))
                .toList();

        for (AbstractWidget widget : rowWidgets) removeWidget(widget);
        rowWidgets.clear();
        int start = page * PAGE_SIZE;
        int end = Math.min(matches.size(), start + PAGE_SIZE);
        int y = 112;
        for (int i = start; i < end; i++) {
            String name = matches.get(i).getKey();
            Button remove = Button.builder(Component.literal("REMOVE"), button -> delete(name))
                    .bounds(width / 2 + 112, y + 5, 68, 20).build();
            rowWidgets.add(remove);
            addRenderableWidget(remove);
            y += 42;
        }
    }

    private String distanceText(Waypoint waypoint) {
        if (minecraft.player == null || minecraft.level == null
                || !minecraft.level.dimension().identifier().toString().equals(waypoint.dimension)) {
            return "different dimension";
        }
        double dx = minecraft.player.getX() - waypoint.x;
        double dy = minecraft.player.getY() - waypoint.y;
        double dz = minecraft.player.getZ() - waypoint.z;
        return String.format(Locale.ROOT, "%.0f blocks away", Math.sqrt(dx * dx + dy * dy + dz * dz));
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
        graphics.drawCenteredString(font, matches.size() + " saved waypoints  |  local coordinates only",
                width / 2, 94, 0xFF91A5BD);
        int start = page * PAGE_SIZE;
        int end = Math.min(matches.size(), start + PAGE_SIZE);
        int y = 112;
        for (int i = start; i < end; i++) {
            var entry = matches.get(i);
            Waypoint waypoint = entry.getValue();
            graphics.fill(width / 2 - 184, y, width / 2 + 184, y + 38, 0xDD111B2B);
            graphics.fill(width / 2 - 184, y, width / 2 - 181, y + 38, 0xFF56C8FF);
            graphics.drawString(font, font.plainSubstrByWidth(entry.getKey(), 250),
                    width / 2 - 174, y + 4, 0xFFF2F7FF, false);
            String detail = waypoint.dimension + "  |  " + waypoint.x + ", " + waypoint.y + ", " + waypoint.z
                    + "  |  " + distanceText(waypoint);
            graphics.drawString(font, font.plainSubstrByWidth(detail, 280),
                    width / 2 - 174, y + 19, 0xFF91A5BD, false);
            y += 42;
        }
        if (matches.isEmpty()) {
            graphics.drawCenteredString(font, "No waypoints match this search.",
                    width / 2, 190, 0xFF91A5BD);
        }
        graphics.drawCenteredString(font, status, width / 2, height - 62, 0xFF91A5BD);
        graphics.drawCenteredString(font, "Page " + (page + 1) + " / "
                        + Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE),
                width / 2, height - 50, 0xFF91A5BD);
    }

    @Override
    public void onClose() {
        EssentialsRuntime.save();
        minecraft.setScreen(parent);
    }
}
