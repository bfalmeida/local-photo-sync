package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.config.SyncProperties;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.SyncStatistics;
import com.github.bfalmeida.photosync.model.SyncSettings;
import com.github.bfalmeida.photosync.model.MediaType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SyncServiceTest {

    private MediaFileScanner scanner;
    private FilenameDateExtractor extractor;
    private ExifMetadataService exif;
    private FileCopyService copy;
    private ValkeyStateService stateService;
    private HashingService hashing;
    private SyncEventBus eventBus;
    private SyncProperties syncProperties;
    private SyncService service;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        scanner = mock(MediaFileScanner.class);
        extractor = mock(FilenameDateExtractor.class);
        exif = mock(ExifMetadataService.class);
        copy = mock(FileCopyService.class);
        stateService = mock(ValkeyStateService.class);
        hashing = mock(HashingService.class);
        eventBus = mock(SyncEventBus.class);
        syncProperties = new SyncProperties(4, "Photos", "Videos", "WhatsApp", 120);
        service = new SyncService(scanner, extractor, exif, copy, stateService, hashing, eventBus, syncProperties);
    }

    @Test
    void testSynchronizeBasicFlow() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);

        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false, "test-session", true, false, false);
        
        // Mock scanner to return empty for basic flow
        when(scanner.scanToList(any())).thenReturn(java.util.List.of());
        
        // Mock Valkey operations to return success
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        
        SyncStatistics stats = service.synchronize(settings);
        assertNotNull(stats);
        verify(stateService).createSession(eq("test-session"), anyString(), anyString(), eq(false));
    }

    @Test
    void testProcessFile_SkipsVanishedFile() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);

        // Create a file that we'll delete before processing
        Path vanishedFile = source.resolve("photo.jpg");
        Files.writeString(vanishedFile, "content");
        Path actualPath = vanishedFile; // Keep reference to the path

        // Create a media file pointing to where the file was
        MediaFile vanishedMediaFile = new MediaFile(actualPath, "photo.jpg", MediaType.PHOTO, null);

        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false, "test-session", true, false, false);

        // File is deleted before processing (simulates race condition)
        Files.delete(vanishedFile);

        // Mock to return the vanished file in the list
        when(scanner.scanToList(source)).thenReturn(Arrays.asList(vanishedMediaFile));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));

        SyncStatistics stats = service.synchronize(settings);

        // Should skip the vanished file without crashing
        assertEquals(0, stats.getCopied());
        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getErrors());
    }

    @Test
    void testProcessFile_SkipsFileWithNullMediaFile() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);

        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false, "test-session", true, false, false);

        // Return null media file to simulate edge case (use Arrays.asList to allow null elements)
        when(scanner.scanToList(source)).thenReturn(Arrays.asList((MediaFile) null));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));

        SyncStatistics stats = service.synchronize(settings);

        // Should handle null gracefully
        assertEquals(0, stats.getCopied());
        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getErrors());
    }

    @Test
    void testDryRunPersistsState() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);

        // Create a real file for testing
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "test content");

        MediaFile testFile = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        String fileHash = "hash-test-dryrun";

        // Execute in dry-run mode (execute=false)
        SyncSettings settings = new SyncSettings(source, dest, false, "undated", false, false, "dry-run-test", true, false, false);

        Path expectedDestination = dest.resolve("2023/01/Photos/IMG_20230101_120000.jpg");
        when(copy.resolveDestinationPath(any(), any(), any())).thenReturn(expectedDestination);
        when(scanner.scanToList(source)).thenReturn(Arrays.asList(testFile));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.markAsProcessedWithMetadata(anyString(), anyString(), anyString(), 
                                                      anyString(), anyLong(), anyLong(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(hashing.calculateHash(any())).thenReturn(fileHash);
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));

        SyncStatistics stats = service.synchronize(settings);

        // Dry-run should increment copied count
        assertEquals(1, stats.getCopied(), "Dry-run should count file as copied");

        // Verify state persistence was called even in dry-run mode
        verify(stateService).markAsProcessedWithMetadata(eq("dry-run-test"), anyString(), eq(fileHash),
                                                         eq(expectedDestination.toString()), anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void testExecute_UsesConfiguredFolderNamesForCopy() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);

        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "photo content");
        MediaFile scannedFile = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        SyncProperties customProperties = new SyncProperties(2, "Images", "Movies", "WA", 120);
        FileCopyService realCopyService = new FileCopyService(hashing, customProperties);
        SyncService customService = new SyncService(scanner, extractor, exif, realCopyService,
                stateService, hashing, eventBus, customProperties);

        when(scanner.scanToList(source)).thenReturn(List.of(scannedFile));
        when(extractor.extract("IMG_20230101_120000.jpg"))
                .thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn("hash");

        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "custom-folder-test", false, false, false);

        SyncStatistics stats = customService.synchronize(settings);

        assertEquals(1, stats.getCopied());
        assertEquals(0, stats.getErrors());
        assertTrue(Files.exists(dest.resolve("2023/01/Images/IMG_20230101_120000.jpg")));
        assertFalse(Files.exists(dest.resolve("2023/01/Photos")));
    }
}