package com.planetstudios.essentials.client;

import com.planetstudios.essentials.EssentialsRuntime;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Searchable command palette for Planet Essentials screens and safe client-side toggles. */
public final class CommandCenterScreen extends Screen {
    private record Action(String title, String keywords, Runnable execute) {}

    private final Screen parent;
    private EditBox search;
    private final List<AbstractWidget> resultWidgets = new ArrayList<>();
    private String status = "Search screens, settings, and quick actions.";
    private static final int ACCENT = 0xFF56C8FF;

    public CommandCenterScreen(Screen parent) {
        super(Component.literal("COMMAND CENTER"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        search = new EditBox(font, center - 180, 54, 360, 22, Component.literal("Search actions"));
        search.setHint(Component.literal("Try: performance, HUD, shaders, profiles..."));
        search.setMaxLength(100);
        search.setResponder(value -> rebuildResults());
        addRenderableWidget(search);
        rebuildResults();
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> minecraft.setScreen(parent))
                .bounds(center - 48, height - 34, 96, 22).build());
    }

    private List<Action> actions() {
        List<Action> actions = new ArrayList<>();
        actions.add(new Action("SETTINGS LIBRARY", "settings vanilla options search", () ->
                minecraft.setScreen(new SettingsSearchScreen(this))));
        actions.add(new Action("HUD EDITOR", "hud widgets position scale opacity layout", () ->
                minecraft.setScreen(new HudEditorScreen(this))));
        actions.add(new Action("PERFORMANCE ANALYZER", "fps frame time cpu memory ping benchmark", () ->
                minecraft.setScreen(new PerformanceScreen(this))));
        actions.add(new Action("SPACE RENDERER DIAGNOSTICS", "terrain renderer GPU cache uploads fallback parity",
                () -> minecraft.setScreen(new SpaceRendererDiagnosticsScreen(this))));
        actions.add(new Action("KEYBIND SEARCH", "keybind controls keyboard shortcuts", () ->
                minecraft.setScreen(new KeybindSearchScreen(this))));
        actions.add(new Action("PRISM CONTROLS", "shader packs graphics fxaa rendering", () ->
                minecraft.setScreen(new ShaderSettingsScreen(this))));
        actions.add(new Action("PROFILES", "configuration presets import export", () ->
                minecraft.setScreen(new ProfilesScreen(this))));
        actions.add(new Action("FEATURE PRIORITIES", "scheduler optimization priorities", () ->
                minecraft.setScreen(new FeaturePriorityScreen(this))));
        actions.add(new Action("RESOURCE PACKS", "textures sounds animations assets", () ->
                minecraft.setScreen(new ResourcePackSettingsScreen(this))));
        actions.add(new Action("SCREENSHOT MANAGER", "screenshots browse search sort open folder images",
                () -> minecraft.setScreen(new ScreenshotManagerScreen(this))));
        actions.add(new Action("WAYPOINT MANAGER", "waypoints locations coordinates distance dimension",
                () -> minecraft.setScreen(new WaypointManagerScreen(this))));
        actions.add(new Action("WORLD INFO", "world dimension coordinates chunk facing time server",
                () -> minecraft.setScreen(new WorldInfoScreen(this))));
        actions.add(new Action("SYSTEM CONTROLS", "diagnostics performance monitoring chunk scheduler", () ->
                minecraft.setScreen(new SettingsCategoryScreen(this, "systems"))));
        actions.add(new Action("COMBAT FEATURES", "combo counter crosshair pvp", () ->
                minecraft.setScreen(new SettingsCategoryScreen(this, "combat"))));
        actions.add(new Action("TOGGLE FPS HUD", "show hide frames per second overlay", () -> {
            EssentialsRuntime.config().fpsHudEnabled = !EssentialsRuntime.config().fpsHudEnabled;
            EssentialsRuntime.save();
            rebuildResults();
            status = "FPS HUD " + (EssentialsRuntime.config().fpsHudEnabled ? "enabled." : "disabled.");
        }));
        actions.add(new Action("TOGGLE COMBO COUNTER", "show hide combat streak", () -> {
            EssentialsRuntime.config().comboCounterEnabled = !EssentialsRuntime.config().comboCounterEnabled;
            EssentialsRuntime.save();
            rebuildResults();
            status = "Combo counter " + (EssentialsRuntime.config().comboCounterEnabled ? "enabled." : "disabled.");
        }));
        actions.add(new Action("TOGGLE PERFORMANCE MONITORING", "fps sampling frame time telemetry", () -> {
            EssentialsRuntime.config().performanceMonitoringEnabled = !EssentialsRuntime.config().performanceMonitoringEnabled;
            EssentialsRuntime.save();
            rebuildResults();
            status = "Performance monitoring " + (EssentialsRuntime.config().performanceMonitoringEnabled
                    ? "enabled." : "disabled.");
        }));
        return actions;
    }

    private void rebuildResults() {
        if (search == null) return;
        for (AbstractWidget widget : resultWidgets) removeWidget(widget);
        resultWidgets.clear();

        String query = search.getValue().trim().toLowerCase(Locale.ROOT);
        List<Action> matches = actions().stream()
                .filter(action -> matchesQuery(action.title() + " " + action.keywords(), query))
                .toList();
        int startY = 96;
        int row = 0;
        for (Action action : matches) {
            if (row >= 8) break;
            Button button = Button.builder(Component.literal(action.title() + "   >"), ignored -> action.execute().run())
                    .bounds(width / 2 - 180, startY + row * 32, 360, 24).build();
            resultWidgets.add(button);
            addRenderableWidget(button);
            row++;
        }
        if (matches.isEmpty()) status = "No matching actions. Try another keyword.";
        else if (row < matches.size()) status = matches.size() + " matches. Refine your search to narrow the list.";
        else status = "Showing " + matches.size() + " actions.";
    }

    private static boolean matchesQuery(String haystack, String query) {
        if (query.isEmpty()) return true;
        String normalized = haystack.toLowerCase(Locale.ROOT);
        for (String token : query.split("\\s+")) {
            if (!normalized.contains(token)) return false;
        }
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xE9080D17);
        int panelWidth = Math.min(620, width - 28);
        int left = (width - panelWidth) / 2;
        graphics.fill(left, 22, left + panelWidth, height - 18, 0xF0111A29);
        graphics.fill(left, 22, left + panelWidth, 25, ACCENT);
        graphics.drawString(font, "PLANET ESSENTIALS  /  COMMAND CENTER", left + 18, 34, 0xFFF2F7FF, false);
        graphics.drawString(font, "SEARCHABLE SCREENS + QUICK ACTIONS", left + 18, 78, 0xFF91A5BD, false);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, status, width / 2, height - 54, 0xFF91A5BD);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
