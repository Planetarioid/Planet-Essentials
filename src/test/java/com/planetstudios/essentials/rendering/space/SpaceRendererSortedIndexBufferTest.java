package com.planetstudios.essentials.rendering.space;

import org.junit.jupiter.api.Test;
import java.nio.ByteOrder;
import static org.junit.jupiter.api.Assertions.*;

class SpaceRendererSortedIndexBufferTest {
    @Test void encodesUnsignedShortIndicesInLittleEndianOrder() {
        var bytes = SpaceRendererSortedIndexBuffer.encode(new short[]{0, 1, 255, (short) 0xFFFF, 2, 3});
        assertEquals(ByteOrder.LITTLE_ENDIAN, bytes.order());
        assertEquals(12, bytes.remaining());
        assertEquals(0, bytes.getShort());
        assertEquals(1, bytes.getShort());
        assertEquals(255, bytes.getShort());
        assertEquals((short) 0xFFFF, bytes.getShort());
        assertEquals(2, bytes.getShort());
        assertEquals(3, bytes.getShort());
    }

    @Test void packsDrawRangesWithoutOverlap() {
        var ranges = SpaceRendererSortedIndexBuffer.layoutIndexCounts(java.util.List.of(6, 12, 18));
        assertEquals(3, ranges.size());
        assertEquals(new SpaceRendererSortedIndexBuffer.IndexRange(0, 6, 12), ranges.get(0));
        assertEquals(new SpaceRendererSortedIndexBuffer.IndexRange(6, 12, 24), ranges.get(1));
        assertEquals(new SpaceRendererSortedIndexBuffer.IndexRange(18, 18, 36), ranges.get(2));
    }

    @Test void rejectsInvalidPackedRangeCounts() {
        assertThrows(IllegalArgumentException.class,
                () -> SpaceRendererSortedIndexBuffer.layoutIndexCounts(java.util.List.of(6, 7)));
    }

    @Test void rejectsEmptyOrIncompleteIndexStreams() {
        assertThrows(IllegalArgumentException.class, () -> SpaceRendererSortedIndexBuffer.encode(new short[0]));
        assertThrows(IllegalArgumentException.class, () -> SpaceRendererSortedIndexBuffer.encode(new short[]{0,1,2}));
    }
}
