package com.planetstudios.essentials.config;

import com.planetstudios.essentials.hud.HudAnchor;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HudPresetCodecTest {
    @Test void roundTripsWidgetPlacements() {
        Map<String, HudWidgetPlacement> original = Map.of(
                "planet_essentials:keystrokes",
                new HudWidgetPlacement(HudAnchor.BOTTOM_LEFT, 12, -24, true));
        Map<String, HudWidgetPlacement> decoded = HudPresetCodec.decode(HudPresetCodec.encode(original));
        assertEquals(HudAnchor.BOTTOM_LEFT, decoded.get("planet_essentials:keystrokes").anchor);
        assertEquals(12, decoded.get("planet_essentials:keystrokes").offsetX);
        assertEquals(-24, decoded.get("planet_essentials:keystrokes").offsetY);
        original.get("planet_essentials:keystrokes").scale = 1.4f;
        original.get("planet_essentials:keystrokes").opacity = 180;
        original.get("planet_essentials:keystrokes").color = 0x56C8FF;
        decoded = HudPresetCodec.decode(HudPresetCodec.encode(original));
        assertEquals(1.4f, decoded.get("planet_essentials:keystrokes").scale, 0.0001f);
        assertEquals(180, decoded.get("planet_essentials:keystrokes").opacity);
        assertEquals(0x56C8FF, decoded.get("planet_essentials:keystrokes").color);
    }

    @Test void readsVersionOnePresetsWithDefaultScaleAndOpacity() {
        String legacy = "{\"format\":\"space-client-hud\",\"version\":1,\"placements\":{\"planet_essentials:fps\":{\"anchor\":\"TOP_LEFT\",\"offsetX\":2,\"offsetY\":3,\"enabled\":true}}}";
        var decoded = HudPresetCodec.decode(legacy);
        assertEquals(1.0f, decoded.get("planet_essentials:fps").scale);
        assertEquals(255, decoded.get("planet_essentials:fps").opacity);
        assertEquals(-1, decoded.get("planet_essentials:fps").color);
    }

    @Test void rejectsUnrecognizedPresetFormat() {
        assertThrows(IllegalArgumentException.class, () -> HudPresetCodec.decode("{\"format\":\"other\"}"));
    }
}
