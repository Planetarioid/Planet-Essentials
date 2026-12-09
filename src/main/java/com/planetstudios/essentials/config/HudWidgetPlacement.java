package com.planetstudios.essentials.config;

import com.planetstudios.essentials.hud.HudAnchor;

/** Persisted user placement and visibility for one HUD widget. */
public final class HudWidgetPlacement {
    public HudAnchor anchor;
    public int offsetX;
    public int offsetY;
    public boolean enabled = true;
    public float scale = 1.0f;
    public int opacity = 255;
    /** RGB override; -1 preserves the widget's built-in color. */
    public int color = -1;

    public HudWidgetPlacement() {}

    public HudWidgetPlacement(HudAnchor anchor, int offsetX, int offsetY, boolean enabled) {
        this.anchor = anchor;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.enabled = enabled;
        validate();
    }

    public void validate() {
        if (anchor == null) anchor = HudAnchor.TOP_LEFT;
        offsetX = Math.max(-2000, Math.min(2000, offsetX));
        offsetY = Math.max(-2000, Math.min(2000, offsetY));
        if (!Float.isFinite(scale)) scale = 1.0f;
        scale = Math.max(0.5f, Math.min(2.0f, scale));
        opacity = Math.max(0, Math.min(255, opacity));
        if (color < -1 || color > 0xFFFFFF) color = -1;
    }
}
