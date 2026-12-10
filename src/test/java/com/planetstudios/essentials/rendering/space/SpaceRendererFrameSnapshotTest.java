package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpaceRendererFrameSnapshotTest {
    @Test void emptyFrameIsNotEligibleForSubmission() {
        var snapshot = SpaceRendererFrameSnapshot.empty(1);
        assertFalse(snapshot.isComplete());
        assertFalse(snapshot.maySubmit());
        assertEquals(0, snapshot.requiredDraws());
        assertTrue(snapshot.preparedTranslucentDraws().isEmpty());
    }

    @Test void rejectsDuplicateVanillaDrawIdentity() {
        Object draw = new Object();
        var section = new SpaceRendererSectionManager.SectionKey("minecraft:overworld", 0, 0, 0);
        var input = new SpaceRendererFrameSnapshot.DrawInput(
                draw, section, "planet_essentials:terrain/vanilla/solid",
                com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage.BEFORE_ENTITIES,
                "solid", 0);
        assertThrows(IllegalArgumentException.class, () ->
                SpaceRendererFrameSnapshot.capture(1, List.of(input, input), ignored -> null));
    }

    @Test void missingGpuMeshesMakeTheWholeFrameIneligible() {
        Object draw = new Object();
        var section = new SpaceRendererSectionManager.SectionKey("minecraft:overworld", 0, 0, 0);
        var input = new SpaceRendererFrameSnapshot.DrawInput(
                draw, section, "planet_essentials:terrain/vanilla/solid",
                com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage.BEFORE_ENTITIES,
                "solid", 0);
        var snapshot = SpaceRendererFrameSnapshot.capture(2, List.of(input), ignored -> null);
        assertFalse(snapshot.isComplete());
        assertEquals(1, snapshot.requiredDraws());
        assertEquals(1, snapshot.missingMeshes());
        assertTrue(snapshot.draws().isEmpty());
    }

    @Test void rejectsRenderStageThatDoesNotMatchTranslucentLayer() {
        Object draw = new Object();
        var section = new SpaceRendererSectionManager.SectionKey("minecraft:overworld", 0, 0, 0);
        assertThrows(IllegalArgumentException.class, () ->
                new SpaceRendererFrameSnapshot.DrawInput(draw, section,
                        "planet_essentials:terrain/vanilla/translucent",
                        com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage.BEFORE_ENTITIES,
                        "translucent", 0));
    }

    @Test void acceptsTranslucentDrawOnlyAtBeforeTranslucentStage() {
        Object draw = new Object();
        var section = new SpaceRendererSectionManager.SectionKey("minecraft:overworld", 0, 0, 0);
        var input = new SpaceRendererFrameSnapshot.DrawInput(draw, section,
                "planet_essentials:terrain/vanilla/translucent",
                com.planetstudios.essentials.rendering.shaders.client.PrismFrameStage.BEFORE_TRANSLUCENT,
                "translucent", 0);
        assertEquals("translucent", input.layerId());
    }

    @Test void sortedIndexBudgetsAreCentralizedAndBounded() {
        assertEquals(4096, SpaceRendererFrameSnapshot.MAX_SORTED_INDEX_DRAWS_PER_FRAME);
        assertEquals(32L * 1024 * 1024, SpaceRendererFrameSnapshot.MAX_SORTED_INDEX_BYTES_PER_FRAME);
    }

    @Test void estimatesSortedIndexBytesBeforeAllocatingIndices() {
        assertEquals(12, SpaceRendererFrameSnapshot.sortedIndexBytesForVertexCount(4));
        assertEquals(196_608, SpaceRendererFrameSnapshot.sortedIndexBytesForVertexCount(65_536));
    }

    @Test void rejectsTranslucentSectionsBeyondUnsignedShortQuadLimitBeforeSorting() {
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererFrameSnapshot.sortedIndexBytesForVertexCount(65_540));
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererFrameSnapshot.sortedIndexBytesForVertexCount(5));
    }

    @Test void requiresPositiveFrameSequence() {
        assertThrows(IllegalArgumentException.class, () -> SpaceRendererFrameSnapshot.empty(0));
    }
}
