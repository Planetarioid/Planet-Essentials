package com.planetstudios.essentials.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScreenshotIndexTest {
    @TempDir Path temp;

    @Test
    void scansOnlyRegularPngFilesAndDefaultsToNewestFirst() throws Exception {
        Path older = Files.writeString(temp.resolve("older.png"), "older");
        Path newer = Files.writeString(temp.resolve("newer.PNG"), "newer");
        Files.writeString(temp.resolve("notes.txt"), "not an image");
        Files.createDirectory(temp.resolve("folder.png"));
        Files.setLastModifiedTime(older, FileTime.fromMillis(1_000L));
        Files.setLastModifiedTime(newer, FileTime.fromMillis(2_000L));

        List<ScreenshotIndex.Entry> entries = ScreenshotIndex.scan(temp);

        assertEquals(List.of("newer.PNG", "older.png"),
                entries.stream().map(ScreenshotIndex.Entry::fileName).toList());
        assertEquals(5L, entries.get(1).sizeBytes());
    }

    @Test
    void supportsOldestAndNameSorting() throws Exception {
        Path zebra = Files.writeString(temp.resolve("zebra.png"), "z");
        Path alpha = Files.writeString(temp.resolve("alpha.png"), "a");
        Files.setLastModifiedTime(zebra, FileTime.fromMillis(2_000L));
        Files.setLastModifiedTime(alpha, FileTime.fromMillis(1_000L));
        List<ScreenshotIndex.Entry> entries = ScreenshotIndex.scan(temp);

        assertEquals("alpha.png", ScreenshotIndex.sort(entries, ScreenshotIndex.SortOrder.OLDEST)
                .getFirst().fileName());
        assertEquals("alpha.png", ScreenshotIndex.sort(entries, ScreenshotIndex.SortOrder.NAME)
                .getFirst().fileName());
    }

    @Test
    void returnsEmptyWhenScreenshotFolderDoesNotExist() {
        assertTrue(ScreenshotIndex.scan(temp.resolve("missing")).isEmpty());
    }

    @Test
    void cyclesSortModesInStableOrder() {
        assertEquals(ScreenshotIndex.SortOrder.OLDEST, ScreenshotIndex.SortOrder.NEWEST.next());
        assertEquals(ScreenshotIndex.SortOrder.NAME, ScreenshotIndex.SortOrder.OLDEST.next());
        assertEquals(ScreenshotIndex.SortOrder.NEWEST, ScreenshotIndex.SortOrder.NAME.next());
    }
}
