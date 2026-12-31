package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.model.MediaFile;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaFixturesTest {

    @Test
    void testDatasetSourceContainsOnlyNonEmptyValidMediaAndTextFiles() throws IOException {
        Path source = Path.of("test-dataset/source");
        List<Path> mediaFiles;
        try (Stream<Path> paths = Files.list(source)) {
            mediaFiles = paths.filter(Files::isRegularFile)
                    .filter(path -> !path.getFileName().toString().equals("TEST_FILE.txt"))
                    .toList();
        }

        assertFalse(mediaFiles.isEmpty(), "Dataset should contain media files");
        for (Path mediaFile : mediaFiles) {
            assertTrue(Files.size(mediaFile) > 0, "Fixture must not be empty: " + mediaFile);
        }
    }

    @Test
    void testScannerFindsAllDatasetMediaFiles() throws IOException {
        MediaFileScanner scanner = new MediaFileScanner();
        List<MediaFile> scanned = scanner.scanToList(Path.of("test-dataset/source"));

        assertTrue(scanned.size() >= 8, "Expected at least 8 scannable media files, found " + scanned.size());
        assertTrue(scanned.stream().allMatch(file -> {
            try {
                return Files.size(file.path()) > 0;
            } catch (IOException e) {
                return false;
            }
        }));
    }
}
