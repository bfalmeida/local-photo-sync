package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PathSanitizerTest {

    @TempDir
    Path tempDir;

    @Test
    void sanitizeFilename_AllowsLiteralPercent() {
        assertEquals("100% done.jpg", PathSanitizer.sanitizeFilename("100% done.jpg"));
        assertEquals("photo%ZZ.jpg", PathSanitizer.sanitizeFilename("photo%ZZ.jpg"));
    }

    @Test
    void sanitizeFilename_RejectsEncodedTraversal() {
        assertThrows(SecurityException.class,
                () -> PathSanitizer.sanitizeFilename("%2e%2e%2fevil.jpg"));
        assertThrows(SecurityException.class,
                () -> PathSanitizer.sanitizeFilename("..%5cevil.jpg"));
    }

    @Test
    void sanitizeFilename_RejectsPathSeparatorsAndTraversal() {
        assertThrows(SecurityException.class, () -> PathSanitizer.sanitizeFilename("../evil.jpg"));
        assertThrows(SecurityException.class, () -> PathSanitizer.sanitizeFilename("dir/evil.jpg"));
        assertThrows(SecurityException.class, () -> PathSanitizer.sanitizeFilename("dir\\evil.jpg"));
        assertThrows(SecurityException.class, () -> PathSanitizer.sanitizeFilename(" "));
    }

    @Test
    void validateWithinBase_AcceptsRelativePathInsideBase() {
        Path base = Path.of("").toAbsolutePath().normalize();
        Path relative = Path.of("some-file.txt");

        Path validated = PathSanitizer.validateWithinBase(relative, base);

        assertEquals(base.resolve(relative).normalize(), validated);
    }

    @Test
    void validateWithinBase_RejectsEscapingPath() {
        Path base = tempDir.resolve("base");
        Path outside = base.resolve("sub/../../outside");

        assertThrows(SecurityException.class, () -> PathSanitizer.validateWithinBase(outside, base));
    }

    @Test
    void validateFolderName_TrimsValidName() {
        assertEquals("Review Needed", PathSanitizer.validateFolderName("  Review Needed  "));
    }

    @Test
    void validateFolderName_RejectsBlankAndTraversal() {
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName(null));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName("  "));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName("."));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName(".."));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName("../escape"));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName("nested/folder"));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateFolderName("nested\\folder"));
    }

    @Test
    void validateDestination_AcceptsDirectoryOutsideAnySourceParent() throws Exception {
        Path sourceParent = tempDir.resolve("source-root");
        Path destination = tempDir.resolve("other-root/backup");
        java.nio.file.Files.createDirectories(sourceParent);
        java.nio.file.Files.createDirectories(destination);

        Path validated = PathSanitizer.validateDestination(destination.toString());

        assertEquals(destination.toAbsolutePath().normalize(), validated);
    }

    @Test
    void validateDestination_NormalizesNonExistentNestedDestination() {
        Path destination = tempDir.resolve("new/nested/dest");

        Path validated = PathSanitizer.validateDestination(destination.toString());

        assertEquals(destination.toAbsolutePath().normalize(), validated);
    }

    @Test
    void validateDestination_RejectsBlankAndInvalidPaths() {
        assertThrows(SecurityException.class, () -> PathSanitizer.validateDestination(null));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateDestination("   "));
        assertThrows(SecurityException.class, () -> PathSanitizer.validateDestination("bad\u0000path"));
    }

    @Test
    void validateDestination_RejectsExistingFile() throws Exception {
        Path file = tempDir.resolve("not-a-dir.txt");
        java.nio.file.Files.writeString(file, "content");

        assertThrows(SecurityException.class, () -> PathSanitizer.validateDestination(file.toString()));
    }
}