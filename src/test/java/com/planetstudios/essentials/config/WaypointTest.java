package com.planetstudios.essentials.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WaypointTest {
    @Test
    void clampsCoordinatesToSupportedWorldBounds() {
        Waypoint waypoint = new Waypoint("minecraft:overworld", 40_000_000, 4096, -40_000_000);
        assertEquals(30_000_000, waypoint.x);
        assertEquals(2048, waypoint.y);
        assertEquals(-30_000_000, waypoint.z);
    }

    @Test
    void replacesInvalidDimensionWithOverworld() {
        Waypoint waypoint = new Waypoint("../unsafe", 0, 64, 0);
        assertEquals("minecraft:overworld", waypoint.dimension);
    }

    @Test
    void acceptsNamespacedModdedDimensions() {
        Waypoint waypoint = new Waypoint("example:skylands/upper", 10, 80, 20);
        assertEquals("example:skylands/upper", waypoint.dimension);
    }
}
