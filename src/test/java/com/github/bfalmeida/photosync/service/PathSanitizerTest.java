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
}
