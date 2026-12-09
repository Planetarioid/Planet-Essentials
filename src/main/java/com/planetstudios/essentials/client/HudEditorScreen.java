package com.planetstudios.essentials.client;

import com.planetstudios.essentials.EssentialsRuntime;
import com.planetstudios.essentials.config.HudPresetCodec;
import com.planetstudios.essentials.config.HudWidgetPlacement;
import com.planetstudios.essentials.hud.HudAnchor;
import com.planetstudios.essentials.hud.HudWidgetDefinition;
import com.planetstudios.essentials.hud.HudWidgetLayout;
import com.planetstudios.essentials.hud.HudWidgetRegistry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** HUD editor with live layout preview and portable clipboard presets. */
public final class HudEditorScreen extends Screen {
    private static final int ACCENT = 0xFF55C7FF;
    private static final int[] COLOR_VALUES = {
            -1, 0xFFFFFF, 0x56C8FF, 0x65D6A3, 0xFFC36B, 0xFF805F, 0xD58BFF, 0xFF77A8
    };
    private static final String[] COLOR_NAMES = {
            "AUTO", "WHITE", "CYAN", "MINT", "GOLD", "CORAL", "PURPLE", "PINK"
    };
    private final Screen parent;
    private List<HudWidgetDefinition> widgets = List.of();
    private String presetStatus = "HUD presets are portable JSON. Copy, then share the clipboard text.";

    public HudEditorScreen(Screen parent) {
        super(Component.literal("HUD EDITOR"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        widgets = HudWidgetRegistry.snapshot();
        int rowY = 72;
        int left = Math.max(8, (width - 480) / 2);
        for (HudWidgetDefinition definition : widgets) {
            final String id = definition.id();
            addRenderableWidget(Button.builder(toggleLabel(definition), button -> {
                HudWidgetPlacement placement = placement(definition);
                placement.enabled = !placement.enabled;
                saveAndRefresh();
            }).bounds(left, rowY, 90, 20).build());

            addRenderableWidget(Button.builder(anchorLabel(definition), button -> {
                HudWidgetPlacement placement = placement(definition);
                HudAnchor[] anchors = HudAnchor.values();
                placement.anchor = anchors[(placement.anchor.ordinal() + 1) % anchors.length];
                saveAndRefresh();
            }).bounds(left + 94, rowY, 90, 20).build());

            addRenderableWidget(adjustButton("X-", left + 188, rowY, () -> adjust(id, -5, 0)));
            addRenderableWidget(adjustButton("X+", left + 214, rowY, () -> adjust(id, 5, 0)));
            addRenderableWidget(adjustButton("Y-", left + 240, rowY, () -> adjust(id, 0, -5)));
            addRenderableWidget(adjustButton("Y+", left + 266, rowY, () -> adjust(id, 0, 5)));
            addRenderableWidget(adjustButton("SC-", left + 292, rowY, () -> adjustScale(id, -0.1f)));
            addRenderableWidget(adjustButton("SC+", left + 318, rowY, () -> adjustScale(id, 0.1f)));
            addRenderableWidget(adjustButton("OP-", left + 344, rowY, () -> adjustOpacity(id, -16)));
            addRenderableWidget(adjustButton("OP+", left + 370, rowY, () -> adjustOpacity(id, 16)));
            addRenderableWidget(Button.builder(colorLabel(definition), button -> {
                HudWidgetPlacement placement = placement(definition);
                placement.color = nextColor(placement.color);
                saveAndRefresh();
            }).bounds(left + 396, rowY, 36, 20).build());
            addRenderableWidget(Button.builder(Component.literal("RESET"), button -> {
                EssentialsRuntime.config().hudWidgetPlacements.remove(id);
                EssentialsRuntime.save();
                refreshEditor();
            }).bounds(left + 436, rowY, 44, 20).build());
            rowY += 27;
        }

        addRenderableWidget(Button.builder(Component.literal("COPY HUD PRESET"), button -> {
            minecraft.keyboardHandler.setClipboard(HudPresetCodec.encode(
                    EssentialsRuntime.config().hudWidgetPlacements));
            presetStatus = "HUD preset copied to clipboard.";
        }).bounds(width / 2 - 200, height - 62, 130, 20).build());
        addRenderableWidget(Button.builder(Component.literal("PASTE HUD PRESET"), button -> {
            try {
                var imported = HudPresetCodec.decode(minecraft.keyboardHandler.getClipboard());
                EssentialsRuntime.config().hudWidgetPlacements.putAll(imported);
                EssentialsRuntime.save();
                presetStatus = "Imported " + imported.size() + " HUD widget placements.";
                refreshEditor();
            } catch (RuntimeException exception) {
                presetStatus = exception.getMessage();
            }
        }).bounds(width / 2 - 65, height - 62, 130, 20).build());

        addRenderableWidget(Button.builder(Component.literal("RESET ALL"), button -> {
            EssentialsRuntime.config().hudWidgetPlacements.clear();
            EssentialsRuntime.save();
            refreshEditor();
        }).bounds(width / 2 - 104, height - 34, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("BACK"), button -> onClose())
                .bounds(width / 2 + 4, height - 34, 100, 20).build());
    }

    private Button adjustButton(String label, int x, int y, Runnable action) {
        return Button.builder(Component.literal(label), button -> action.run())
                .bounds(x, y, 25, 20).build();
    }

    private void adjust(String id, int dx, int dy) {
        HudWidgetPlacement placement = EssentialsRuntime.config().hudWidgetPlacements.get(id);
        if (placement == null) {
            HudWidgetDefinition definition = HudWidgetRegistry.find(id).orElse(null);
            if (definition == null) return;
            placement = placement(definition);
        }
        placement.offsetX += dx;
        placement.offsetY += dy;
        placement.validate();
        saveAndRefresh();
    }

    private void adjustScale(String id, float delta) {
        HudWidgetPlacement placement = placementForId(id);
        placement.scale = Math.max(0.5f, Math.min(2.0f, placement.scale + delta));
        saveAndRefresh();
    }

    private void adjustOpacity(String id, int delta) {
        HudWidgetPlacement placement = placementForId(id);
        placement.opacity = Math.max(0, Math.min(255, placement.opacity + delta));
        saveAndRefresh();
    }

    private HudWidgetPlacement placementForId(String id) {
        HudWidgetDefinition definition = HudWidgetRegistry.find(id).orElse(null);
        if (definition == null) throw new IllegalArgumentException("Unknown HUD widget: " + id);
        return placement(definition);
    }

    private HudWidgetPlacement placement(HudWidgetDefinition definition) {
        return EssentialsRuntime.config().hudWidgetPlacements.computeIfAbsent(definition.id(),
                id -> new HudWidgetPlacement(definition.defaultAnchor(),
                        definition.defaultOffsetX(), definition.defaultOffsetY(),
                        definition.enabledByDefault()));
    }

    private Component colorLabel(HudWidgetDefinition definition) {
        HudWidgetPlacement placement = placement(definition);
        for (int i = 0; i < COLOR_VALUES.length; i++) {
            if (placement.color == COLOR_VALUES[i]) return Component.literal(COLOR_NAMES[i]);
        }
        return Component.literal("AUTO");
    }

    private static int nextColor(int current) {
        for (int i = 0; i < COLOR_VALUES.length; i++) {
            if (COLOR_VALUES[i] == current) return COLOR_VALUES[(i + 1) % COLOR_VALUES.length];
        }
        return COLOR_VALUES[1];
    }

    private Component toggleLabel(HudWidgetDefinition definition) {
        HudWidgetPlacement placement = placement(definition);
        String name = shortName(definition.id());
        return Component.literal((placement.enabled ? "ON  " : "OFF ") + name);
    }

    private Component anchorLabel(HudWidgetDefinition definition) {
        HudWidgetPlacement placement = placement(definition);
        String anchor = switch (placement.anchor) {
            case TOP_LEFT -> "TL";
            case TOP_CENTER -> "TC";
            case TOP_RIGHT -> "TR";
            case CENTER_LEFT -> "CL";
            case CENTER -> "C";
            case CENTER_RIGHT -> "CR";
            case BOTTOM_LEFT -> "BL";
            case BOTTOM_CENTER -> "BC";
            case BOTTOM_RIGHT -> "BR";
        };
        int opacityPercent = Math.round(placement.opacity * 100.0f / 255.0f);
        return Component.literal(anchor + "  "
                + String.format(java.util.Locale.ROOT, "%.1fx", placement.scale)
                + "  " + opacityPercent + "%");
    }

    private static String shortName(String id) {
        String path = id.substring(id.indexOf(':') + 1);
        return path.length() > 13 ? path.substring(0, 13) : path;
    }

    private void saveAndRefresh() {
        EssentialsRuntime.save();
        refreshEditor();
    }

    private void refreshEditor() {
        minecraft.setScreen(new HudEditorScreen(parent));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 24, 0xFFF4FAFF);
        graphics.drawCenteredString(font, "Toggle, position, scale, fade, and cycle each widget's color.",
                width / 2, 39, 0xFF8FAFC8);
        graphics.drawCenteredString(font, presetStatus, width / 2, 53, 0xFF8FAFC8);

        int previewWidth = Math.min(330, width - 32);
        int previewHeight = Math.min(92, Math.max(48, height - 180 - 108));
        int previewX = (width - previewWidth) / 2;
        int previewY = Math.max(180, height - 180);
        graphics.fill(previewX, previewY, previewX + previewWidth, previewY + previewHeight, 0xDD111B2B);
        graphics.fill(previewX, previewY, previewX + previewWidth, previewY + 2, ACCENT);
        graphics.drawCenteredString(font, "LIVE LAYOUT PREVIEW", width / 2, previewY + 7, 0xFF8FAFC8);

        int innerX = previewX + 8;
        int innerY = previewY + 23;
        int innerWidth = previewWidth - 16;
        int innerHeight = previewHeight - 30;
        for (HudWidgetDefinition definition : widgets) {
            HudWidgetPlacement placement = placement(definition);
            if (!placement.enabled) continue;
            String label = shortName(definition.id());
            int widgetWidth = Math.round(font.width(label) * placement.scale);
            int widgetHeight = Math.round(font.lineHeight * placement.scale);
            HudWidgetLayout.Position position = HudWidgetLayout.resolve(placement.anchor,
                    innerWidth, innerHeight, widgetWidth, widgetHeight,
                    placement.offsetX, placement.offsetY);
            graphics.pose().pushMatrix();
            graphics.pose().translate(innerX + position.x(), innerY + position.y());
            graphics.pose().scale(placement.scale, placement.scale);
            int alpha = 0xFF * placement.opacity / 255;
            int previewColor = placement.color >= 0 ? placement.color : 0x70D7FF;
            graphics.drawString(font, label, 0, 0, (alpha << 24) | previewColor, true);
            graphics.pose().popMatrix();
        }

        graphics.drawCenteredString(font, "Offsets: " + widgets.size()
                + " registered widgets  |  Changes save automatically",
                width / 2, previewY + previewHeight + 8, 0xFF8FAFC8);
    }

    @Override
    public void onClose() {
        EssentialsRuntime.save();
        minecraft.setScreen(parent);
    }
}
