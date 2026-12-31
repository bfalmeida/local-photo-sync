package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.config.SyncProperties;
import com.github.bfalmeida.photosync.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FileCopyServiceTest {

    private FileCopyService fileCopyService;
    private HashingService hashingService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        hashingService = mock(HashingService.class);
        fileCopyService = new FileCopyService(hashingService,
                new SyncProperties(4, "Photos", "Videos", "WhatsApp", 120));
    }

    @Test
    void testCopy_SuccessfulAtomicMove() throws IOException {
        // Setup source and destination
        Path sourceFolder = tempDir.resolve("source");
        Files.createDirectories(sourceFolder);
        Path sourceFile = sourceFolder.resolve("test.jpg");
        Files.writeString(sourceFile, "content");
        
        Path destRoot = tempDir.resolve("dest");
        Files.createDirectories(destRoot);
        
        MediaFile mediaFile = new MediaFile(sourceFile, "test.jpg", MediaType.PHOTO, 
            LocalDateTime.of(2023, 1, 1, 0, 0), false);
        
        String fileHash = "hash123";
        // Mock hash to match for both temp and final
        when(hashingService.calculateHash(any())).thenReturn(fileHash);

        CopyResult result = fileCopyService.copy(mediaFile, destRoot, "undated", fileHash);

        assertEquals(CopyResult.SUCCESS, result);
        assertTrue(Files.exists(destRoot.resolve("2023/01/Photos/test.jpg")));
    }

    @Test
    void testCopy_SkippedIfExists() throws IOException {
        Path sourceFolder = tempDir.resolve("source");
        Files.createDirectories(sourceFolder);
        Path sourceFile = sourceFolder.resolve("exists.jpg");
        Files.writeString(sourceFile, "content");
        
        Path destRoot = tempDir.resolve("dest");
        Files.createDirectories(destRoot);
        
        // Create existing file at destination
        Path destPath = destRoot.resolve("undated/exists.jpg");
        Files.createDirectories(destPath.getParent());
        Files.createFile(destPath);
        
        MediaFile mediaFile = new MediaFile(sourceFile, "exists.jpg", MediaType.PHOTO, null, false);

        CopyResult result = fileCopyService.copy(mediaFile, destRoot, "undated", "hash");

        assertEquals(CopyResult.SKIPPED, result);
    }

    @Test
    void testCopy_ErrorOnHashMismatch() throws IOException {
        Path sourceFolder = tempDir.resolve("source");
        Files.createDirectories(sourceFolder);
        Path sourceFile = sourceFolder.resolve("corrupt.jpg");
        Files.writeString(sourceFile, "content");
        
        Path destRoot = tempDir.resolve("dest");
        Files.createDirectories(destRoot);
        
        MediaFile mediaFile = new MediaFile(sourceFile, "corrupt.jpg", MediaType.PHOTO, 
            LocalDateTime.of(2023, 1, 1, 0, 0), false);
        
        // Mock a mismatch: source hash is "correct", but calculated temp hash is "wrong"
        when(hashingService.calculateHash(any())).thenReturn("wrong-hash");

        CopyResult result = fileCopyService.copy(mediaFile, destRoot, "undated", "correct-hash");

        assertEquals(CopyResult.ERROR, result);
        // Verify temp file was deleted
        assertFalse(Files.list(destRoot.resolve("2023/01/Photos")).anyMatch(p -> p.toString().endsWith(".tmp")));
    }

    @Test
    void testCopy_WhatsAppRouting() throws IOException {
        Path sourceFolder = tempDir.resolve("source");
        Files.createDirectories(sourceFolder);
        Path sourceFile = sourceFolder.resolve("wa.jpg");
        Files.writeString(sourceFile, "content");
        
        Path destRoot = tempDir.resolve("dest");
        Files.createDirectories(destRoot);
        
        MediaFile mediaFile = new MediaFile(sourceFile, "wa.jpg", MediaType.PHOTO, 
            LocalDateTime.of(2023, 1, 1, 0, 0), true);
        
        when(hashingService.calculateHash(any())).thenReturn("hash");

        fileCopyService.copy(mediaFile, destRoot, "undated", "hash");

        assertTrue(Files.exists(destRoot.resolve("2023/01/Photos/WhatsApp/wa.jpg")));
    }

    @Test
    void testCopy_UsesConfiguredFolderNames() throws IOException {
        SyncProperties customProperties = new SyncProperties(4, "Images", "Movies", "WA", 120);
        FileCopyService customService = new FileCopyService(hashingService, customProperties);

        Path sourceFolder = tempDir.resolve("source-custom");
        Files.createDirectories(sourceFolder);
        Path destRoot = tempDir.resolve("dest-custom");
        Files.createDirectories(destRoot);

        Path photoPath = sourceFolder.resolve("photo.jpg");
        Files.writeString(photoPath, "photo");
        Path videoPath = sourceFolder.resolve("video.mp4");
        Files.writeString(videoPath, "video");
        Path waPath = sourceFolder.resolve("wa.jpg");
        Files.writeString(waPath, "wa");

        MediaFile photo = new MediaFile(photoPath, "photo.jpg", MediaType.PHOTO,
                LocalDateTime.of(2023, 1, 1, 0, 0), false);
        MediaFile video = new MediaFile(videoPath, "video.mp4", MediaType.VIDEO,
                LocalDateTime.of(2023, 1, 1, 0, 0), false);
        MediaFile whatsApp = new MediaFile(waPath, "wa.jpg", MediaType.PHOTO,
                LocalDateTime.of(2023, 1, 1, 0, 0), true);

        when(hashingService.calculateHash(any())).thenReturn("hash");

        assertEquals(CopyResult.SUCCESS, customService.copy(photo, destRoot, "undated", "hash"));
        assertEquals(CopyResult.SUCCESS, customService.copy(video, destRoot, "undated", "hash"));
        assertEquals(CopyResult.SUCCESS, customService.copy(whatsApp, destRoot, "undated", "hash"));

        assertTrue(Files.exists(destRoot.resolve("2023/01/Images/photo.jpg")));
        assertTrue(Files.exists(destRoot.resolve("2023/01/Movies/video.mp4")));
        assertTrue(Files.exists(destRoot.resolve("2023/01/Images/WA/wa.jpg")));
        assertFalse(Files.exists(destRoot.resolve("2023/01/Photos")));
        assertFalse(Files.exists(destRoot.resolve("2023/01/Videos")));
    }

    @Test
    void testResolveDestinationPath_UndatedUsesCustomFolder() {
        Path destRoot = tempDir.resolve("dest-undated");
        MediaFile undated = new MediaFile(tempDir.resolve("x.jpg"), "x.jpg", MediaType.PHOTO, null, false);

        Path resolved = fileCopyService.resolveDestinationPath(undated, destRoot, "Review_Needed");

        assertEquals(destRoot.resolve("Review_Needed").resolve("x.jpg"), resolved);
    }

    @Test
    void testResolveDestinationPath_RejectsPathTraversalFilename() {
        Path destRoot = tempDir.resolve("dest-traversal");
        MediaFile malicious = new MediaFile(tempDir.resolve("evil.jpg"), "../evil.jpg", MediaType.PHOTO,
                LocalDateTime.of(2023, 1, 1, 0, 0), false);

        assertThrows(SecurityException.class,
                () -> fileCopyService.resolveDestinationPath(malicious, destRoot, "undated"));
    }

    @Test
    void testResolveDestinationPath_RejectsUndatedFolderTraversal() {
        Path destRoot = tempDir.resolve("dest-undated-traversal");
        MediaFile undated = new MediaFile(tempDir.resolve("x.jpg"), "x.jpg", MediaType.PHOTO, null, false);

        assertThrows(SecurityException.class,
                () -> fileCopyService.resolveDestinationPath(undated, destRoot, "../escape"));
        assertThrows(SecurityException.class,
                () -> fileCopyService.resolveDestinationPath(undated, destRoot, "nested/folder"));
    }

    @Test
    void testResolveDestinationPath_TrimsUndatedFolder() {
        Path destRoot = tempDir.resolve("dest-undated-trim");
        MediaFile undated = new MediaFile(tempDir.resolve("x.jpg"), "x.jpg", MediaType.PHOTO, null, false);

        Path resolved = fileCopyService.resolveDestinationPath(undated, destRoot, "  Review Needed  ");

        assertEquals(destRoot.resolve("Review Needed").resolve("x.jpg"), resolved);
    }

    @Test
    void testCopy_SucceedsWhenStaleTempFileExists() throws IOException {
        Path sourceFolder = tempDir.resolve("source-stale-temp");
        Files.createDirectories(sourceFolder);
        Path sourceFile = sourceFolder.resolve("photo.jpg");
        Files.writeString(sourceFile, "fresh content");

        Path destRoot = tempDir.resolve("dest-stale-temp");
        Path destinationFolder = destRoot.resolve("2023/01/Photos");
        Files.createDirectories(destinationFolder);
        Files.writeString(destinationFolder.resolve("photo.jpg.tmp"), "stale temp content");

        MediaFile mediaFile = new MediaFile(sourceFile, "photo.jpg", MediaType.PHOTO,
                LocalDateTime.of(2023, 1, 1, 0, 0), false);
        when(hashingService.calculateHash(any())).thenReturn("hash");

        CopyResult result = fileCopyService.copy(mediaFile, destRoot, "undated", "hash");

        assertEquals(CopyResult.SUCCESS, result);
        assertEquals("fresh content", Files.readString(destinationFolder.resolve("photo.jpg")));
    }

    @Test
    void testCopy_ReturnsErrorAndCleansTemp_WhenHashingThrowsRuntimeException() throws IOException {
        Path sourceFolder = tempDir.resolve("source-runtime-hash");
        Files.createDirectories(sourceFolder);
        Path sourceFile = sourceFolder.resolve("photo.jpg");
        Files.writeString(sourceFile, "content");
        Path destRoot = tempDir.resolve("dest-runtime-hash");
        MediaFile mediaFile = new MediaFile(sourceFile, "photo.jpg", MediaType.PHOTO,
                LocalDateTime.of(2023, 1, 1, 0, 0), false);
        when(hashingService.calculateHash(any())).thenThrow(new RuntimeException("hashing failed"));

        CopyResult result = fileCopyService.copy(mediaFile, destRoot, "undated", "hash");

        assertEquals(CopyResult.ERROR, result);
        Path destinationFolder = destRoot.resolve("2023/01/Photos");
        assertTrue(Files.exists(destinationFolder));
        try (var files = Files.list(destinationFolder)) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().startsWith(".copy-")));
        }
        assertFalse(Files.exists(destinationFolder.resolve("photo.jpg")));
    }

    @Test
    void testSafeMoveFallback_CleansDestinationAndTemp_WhenHashingThrowsRuntimeException() throws IOException {
        Path destFolder = tempDir.resolve("dest-fallback-runtime");
        Files.createDirectories(destFolder);
        Path tempFile = Files.createTempFile(destFolder, ".copy-", ".tmp");
        Files.writeString(tempFile, "content");
        Path destination = destFolder.resolve("photo.jpg");
        when(hashingService.calculateHash(any())).thenThrow(new RuntimeException("hashing failed"));

        assertThrows(IOException.class,
                () -> fileCopyService.safeMoveFallback(tempFile, destination, "hash"));

        assertFalse(Files.exists(destination));
        assertFalse(Files.exists(tempFile));
    }

    @Test
    void testSafeMoveFallback_DeletesDestinationAndTemp_OnHashMismatch() throws IOException {
        Path destFolder = tempDir.resolve("dest-fallback-mismatch");
        Files.createDirectories(destFolder);
        Path tempFile = Files.createTempFile(destFolder, ".copy-", ".tmp");
        Files.writeString(tempFile, "content");
        Path destination = destFolder.resolve("photo.jpg");
        when(hashingService.calculateHash(any())).thenReturn("wrong-hash");

        assertThrows(IOException.class,
                () -> fileCopyService.safeMoveFallback(tempFile, destination, "expected-hash"));

        assertFalse(Files.exists(destination));
        assertFalse(Files.exists(tempFile));
    }

    @Test
    void testSafeMoveFallback_MovesFileAndDeletesTemp_OnSuccess() throws IOException {
        Path destFolder = tempDir.resolve("dest-fallback-success");
        Files.createDirectories(destFolder);
        Path tempFile = Files.createTempFile(destFolder, ".copy-", ".tmp");
        Files.writeString(tempFile, "content");
        Path destination = destFolder.resolve("photo.jpg");
        when(hashingService.calculateHash(any())).thenReturn("matching-hash");

        fileCopyService.safeMoveFallback(tempFile, destination, "matching-hash");

        assertTrue(Files.exists(destination));
        assertEquals("content", Files.readString(destination));
        assertFalse(Files.exists(tempFile));
    }
}
