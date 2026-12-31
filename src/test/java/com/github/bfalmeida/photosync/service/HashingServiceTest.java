package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class HashingServiceTest {

    private final HashingService hashing = new HashingService();

    @TempDir
    Path tempDir;

    @Test
    void identicalFilesHaveIdenticalHashes() throws IOException {
        Path file1 = tempDir.resolve("file1.jpg");
        Path file2 = tempDir.resolve("file2.jpg");
        Files.writeString(file1, "test content 1");
        Files.writeString(file2, "test content 1");

        String hash1 = hashing.calculateHash(file1);
        String hash2 = hashing.calculateHash(file2);

        assertNotNull(hash1);
        assertFalse(hash1.isBlank());
        assertEquals(hash1, hash2);
    }

    @Test
    void differentFilesHaveDifferentHashes() throws IOException {
        Path file1 = tempDir.resolve("file1.jpg");
        Path file2 = tempDir.resolve("file2.jpg");
        Files.writeString(file1, "content A");
        Files.writeString(file2, "content B");

        assertNotEquals(hashing.calculateHash(file1), hashing.calculateHash(file2));
    }

    @Test
    void missingFileThrowsRuntimeException() {
        Path missing = tempDir.resolve("missing.jpg");

        RuntimeException exception = assertThrows(RuntimeException.class,
                () -> hashing.calculateHash(missing));
        assertTrue(exception.getMessage().contains("Error reading file"));
    }
}
