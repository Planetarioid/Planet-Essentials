package com.planetstudios.essentials.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

/** Read-only index of local Minecraft PNG screenshots. */
public final class ScreenshotIndex {
    private ScreenshotIndex() {}

    public static List<Entry> scan(Path directory) {
        Objects.requireNonNull(directory, "directory");
        if (!Files.isDirectory(directory)) return List.of();
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(ScreenshotIndex::isPng)
                    .map(ScreenshotIndex::entryOrNull)
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparingLong(Entry::modifiedAtMillis).reversed()
                            .thenComparing(Entry::fileName, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read the Minecraft screenshots folder", exception);
        }
    }

    public static List<Entry> sort(List<Entry> entries, SortOrder order) {
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(order, "order");
        Comparator<Entry> comparator = switch (order) {
            case NEWEST -> Comparator.comparingLong(Entry::modifiedAtMillis).reversed()
                    .thenComparing(Entry::fileName, String.CASE_INSENSITIVE_ORDER);
            case OLDEST -> Comparator.comparingLong(Entry::modifiedAtMillis)
                    .thenComparing(Entry::fileName, String.CASE_INSENSITIVE_ORDER);
            case NAME -> Comparator.comparing(Entry::fileName, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Entry::modifiedAtMillis, Comparator.reverseOrder());
        };
        return new ArrayList<>(entries).stream().sorted(comparator).toList();
    }

    private static boolean isPng(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png");
    }

    private static Entry entryOrNull(Path path) {
        try {
            return new Entry(path.toAbsolutePath().normalize(), path.getFileName().toString(),
                    Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis(), Files.size(path));
        } catch (IOException exception) {
            return null;
        }
    }

    public record Entry(Path path, String fileName, long modifiedAtMillis, long sizeBytes) {
        public Entry {
            Objects.requireNonNull(path, "path");
            if (fileName == null || fileName.isBlank() || sizeBytes < 0L) {
                throw new IllegalArgumentException("Invalid screenshot entry");
            }
        }
    }

    public enum SortOrder {
        NEWEST,
        OLDEST,
        NAME;

        public SortOrder next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }
}
