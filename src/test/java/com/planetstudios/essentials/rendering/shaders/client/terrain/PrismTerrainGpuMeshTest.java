package com.planetstudios.essentials.rendering.shaders.client.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrismTerrainGpuMeshTest {
    @Test
    void sharedRangeAcceptsAnExactEndOfBuffer() {
        assertTrue(PrismTerrainGpuMesh.sharedRangeFits(360, 6, 4));
    }

    @Test
    void sharedRangeRejectsAnOverrun() {
        assertFalse(PrismTerrainGpuMesh.sharedRangeFits(359, 6, 4));
    }

    @Test
    void sharedRangeRejectsInvalidCountsAndOffsets() {
        assertFalse(PrismTerrainGpuMesh.sharedRangeFits(4096, -1, 4));
        assertFalse(PrismTerrainGpuMesh.sharedRangeFits(4096, 0, 0));
        assertFalse(PrismTerrainGpuMesh.sharedRangeFits(4096, 0, 6));
        assertFalse(PrismTerrainGpuMesh.sharedRangeFits(4096, 0, -4));
    }

    @Test
    void sharedRangeUsesWideArithmeticForEndVertex() {
        assertFalse(PrismTerrainGpuMesh.sharedRangeFits(4_294_967_296L, Integer.MAX_VALUE, 4));
    }
}
