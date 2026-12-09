package com.planetstudios.essentials.config;

import com.planetstudios.essentials.hud.HudAnchor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudWidgetPlacementTest {
    @Test
    void validatesAnchorAndClampsOffsets() {
        HudWidgetPlacement placement = new HudWidgetPlacement(null, 9000, -9000, false);
        assertEquals(HudAnchor.TOP_LEFT, placement.anchor);
        assertEquals(2000, placement.offsetX);
        assertEquals(-2000, placement.offsetY);
        assertTrue(!placement.enabled);
        assertEquals(1.0f, placement.scale);
        assertEquals(255, placement.opacity);
        assertEquals(-1, placement.color);
    }

    @Test
    void resetsNonFiniteScaleToDefault() {
        HudWidgetPlacement placement = new HudWidgetPlacement(
                HudAnchor.TOP_LEFT, 0, 0, true);
        placement.scale = Float.NaN;
        placement.opacity = 300;
        placement.validate();
        assertEquals(1.0f, placement.scale);
        assertEquals(255, placement.opacity);
    }

    @Test
    void preservesValidPlacement() {
        HudWidgetPlacement placement = new HudWidgetPlacement(
                HudAnchor.BOTTOM_RIGHT, 35, -20, true);
        assertEquals(HudAnchor.BOTTOM_RIGHT, placement.anchor);
        assertEquals(35, placement.offsetX);
        assertEquals(-20, placement.offsetY);
        placement.scale = 0.1f;
        placement.opacity = -5;
        placement.validate();
        assertEquals(0.5f, placement.scale);
        assertEquals(0, placement.opacity);
        placement.color = 0x1234567;
        placement.validate();
        assertEquals(-1, placement.color);
    }
}
