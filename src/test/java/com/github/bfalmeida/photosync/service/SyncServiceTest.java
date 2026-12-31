package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.config.SyncProperties;
import com.github.bfalmeida.photosync.model.CopyResult;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.SyncStatistics;
import com.github.bfalmeida.photosync.model.SyncSettings;
import com.github.bfalmeida.photosync.model.MediaType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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
    void testDryRunDoesNotPersistProcessedState() throws Exception {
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
        when(hashing.calculateHash(any())).thenReturn(fileHash);
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));

        SyncStatistics stats = service.synchronize(settings);

        // Dry-run should increment copied count
        assertEquals(1, stats.getCopied(), "Dry-run should count file as copied");

        // Dry-run must not mark files as processed, or a later execute run would skip them
        verify(stateService, never()).markAsProcessedWithMetadata(anyString(), anyString(), anyString(),
                anyString(), any(), any(), anyBoolean());
        verify(copy, never()).copy(any(), any(), any(), anyString());
    }

    @Test
    void testExecute_CopyErrorRecordsValkeyError() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);

        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "test content");
        MediaFile testFile = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "copy-error-session", true, false, false);
        Path expectedDestination = dest.resolve("2023/01/Photos/IMG_20230101_120000.jpg");
        when(scanner.scanToList(source)).thenReturn(List.of(testFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(copy.resolveDestinationPath(any(), any(), any())).thenReturn(expectedDestination);
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(com.github.bfalmeida.photosync.model.CopyResult.ERROR);
        when(hashing.calculateHash(any())).thenReturn("hash-error");
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.markAsError(anyString(), anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getErrors());
        verify(stateService).markAsError(eq("copy-error-session"), anyString(), eq("File copy failed"));
    }

    @Test
    void testSynchronize_RestoresInterruptFlag() throws Exception {
        Path source = tempDir.resolve("source");
        Path dest = tempDir.resolve("dest");
        Files.createDirectories(source);
        Files.createDirectories(dest);
        Path imagePath = source.resolve("photo.jpg");
        Files.writeString(imagePath, "test content");
        MediaFile testFile = new MediaFile(imagePath, "photo.jpg", MediaType.PHOTO, null, false);

        java.util.concurrent.CountDownLatch workerStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseWorker = new java.util.concurrent.CountDownLatch(1);
        when(scanner.scanToList(source)).thenReturn(List.of(testFile));
        when(hashing.calculateHash(any())).thenAnswer(invocation -> {
            workerStarted.countDown();
            releaseWorker.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return "hash";
        });

        Thread testThread = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            try {
                if (workerStarted.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    Thread.sleep(50);
                    testThread.interrupt();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                releaseWorker.countDown();
            }
        });
        interrupter.start();
        try {
            service.synchronize(new SyncSettings(source, dest, true, "undated", false, false,
                    "interrupt-session", false, false, false));
            assertTrue(Thread.currentThread().isInterrupted(), "Interrupt flag should be restored");
        } finally {
            Thread.interrupted();
            interrupter.join(5000);
        }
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


    @Test
    void testSynchronize_MissingSourcePublishesError() throws Exception {
        Path source = tempDir.resolve("missing");
        Path dest = tempDir.resolve("dest");
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "missing-source", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(0, stats.getFilesFound());
        assertEquals(0, stats.getErrors());
        verifyNoInteractions(scanner);
        verify(eventBus).publish(eq(SyncEventBus.EventType.ERROR), isNull(),
                contains("Source folder does not exist"));
    }

    @Test
    void testSynchronize_ClearStateSuccessAndFailure() throws Exception {
        Path source = tempDir.resolve("source-clear");
        Path dest = tempDir.resolve("dest-clear");
        Files.createDirectories(source);
        when(scanner.scanToList(source)).thenReturn(List.of());
        when(stateService.flushDb()).thenReturn(ValkeyResult.success(null));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString()))
                .thenReturn(ValkeyResult.success(null));

        SyncSettings base = new SyncSettings(source, dest, true, "undated", false, true,
                "clear-session", true, false, false);
        service.synchronize(base);
        verify(stateService).flushDb();
        verify(eventBus).publish(eq(SyncEventBus.EventType.COMPLETE), isNull(), anyString());

        when(stateService.flushDb()).thenReturn(ValkeyResult.failure(ValkeyError.FLUSH_FAILED));
        service.synchronize(base);
        verify(stateService, times(2)).flushDb();
        verify(stateService, times(2)).createSession(eq("clear-session"), anyString(), anyString(), eq(false));
    }

    @Test
    void testSynchronize_ClearStateIgnoredWithoutValkey() throws Exception {
        Path source = tempDir.resolve("source-stateless-clear");
        Path dest = tempDir.resolve("dest-stateless-clear");
        Files.createDirectories(source);
        when(scanner.scanToList(source)).thenReturn(List.of());
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, true,
                "stateless-clear", false, false, false);

        service.synchronize(settings);

        verify(stateService, never()).flushDb();
        verify(eventBus).publish(eq(SyncEventBus.EventType.COMPLETE), isNull(), anyString());
    }

    @Test
    void testSynchronize_SessionCreateAndStatusFailureStillCompletes() throws Exception {
        Path source = tempDir.resolve("source-session");
        Path dest = tempDir.resolve("dest-session");
        Files.createDirectories(source);
        when(scanner.scanToList(source)).thenReturn(List.of());
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.failure(ValkeyError.SESSION_CREATE_FAILED));
        when(stateService.updateSessionStatus(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.STATUS_UPDATE_FAILED));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "resume-session", true, false, true);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(0, stats.getErrors());
        verify(eventBus).publish(eq(SyncEventBus.EventType.ERROR), isNull(),
                contains("Failed to initialize state"));
        verify(eventBus).publish(eq(SyncEventBus.EventType.COMPLETE), isNull(), anyString());
    }

    @Test
    void testSynchronize_ScanIOExceptionPublishesCriticalError() throws Exception {
        Path source = tempDir.resolve("source-scan-error");
        Path dest = tempDir.resolve("dest-scan-error");
        Files.createDirectories(source);
        when(scanner.scanToList(source)).thenThrow(new IOException("scan failed"));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "scan-error", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getErrors());
        verify(eventBus).publish(eq(SyncEventBus.EventType.ERROR), isNull(), contains("scan failed"));
        verify(eventBus, never()).publish(eq(SyncEventBus.EventType.COMPLETE), any(), anyString());
    }

    @Test
    void testSynchronize_TaskExecutionExceptionIsLoggedAndSyncCompletes() throws Exception {
        Path source = tempDir.resolve("source-exec-ex");
        Path dest = tempDir.resolve("dest-exec-ex");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        doThrow(new RuntimeException("progress failure"))
                .when(eventBus).publishProgress(anyInt(), anyInt(), anyInt(), anyInt());
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "exec-ex", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        verify(eventBus).publish(eq(SyncEventBus.EventType.COMPLETE), isNull(), anyString());
    }

    @Test
    void testSynchronize_TaskTimeoutCancelsBlockedTask() throws Exception {
        SyncProperties timeoutProperties = mock(SyncProperties.class);
        when(timeoutProperties.threads()).thenReturn(1);
        when(timeoutProperties.taskTimeoutMinutes()).thenReturn(0);
        SyncService timeoutService = new SyncService(scanner, extractor, exif, copy,
                stateService, hashing, eventBus, timeoutProperties);
        Path source = tempDir.resolve("source-timeout");
        Path dest = tempDir.resolve("dest-timeout");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");

        CountDownLatch hashStarted = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(scanner.scanToList(source)).thenReturn(List.of(new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO)));
        when(hashing.calculateHash(any())).thenAnswer(invocation -> {
            hashStarted.countDown();
            while (true) {
                try {
                    release.await();
                    return "hash";
                } catch (InterruptedException e) {
                    interrupted.countDown();
                }
            }
        });
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "timeout-session", false, false, false);
        AtomicReference<SyncStatistics> result = new AtomicReference<>();
        Thread runner = new Thread(() -> result.set(timeoutService.synchronize(settings)));
        runner.start();
        try {
            assertTrue(hashStarted.await(5, TimeUnit.SECONDS));
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            runner.join(5000);
        }
        assertFalse(runner.isAlive());
        assertNotNull(result.get());
    }

    @Test
    void testProcessFile_SkipsFileWithNullPath() throws Exception {
        Path source = tempDir.resolve("source-null-path");
        Path dest = tempDir.resolve("dest-null-path");
        Files.createDirectories(source);
        MediaFile mediaFile = new MediaFile(null, "photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "null-path", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getErrors());
    }

    @Test
    void testProcessFile_ProcessedFileIsSkippedWithValkeyStat() throws Exception {
        Path source = tempDir.resolve("source-processed");
        Path dest = tempDir.resolve("dest-processed");
        Files.createDirectories(source);
        Path imagePath = source.resolve("photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed("processed-session", "photo.jpg")).thenReturn(ValkeyResult.success(true));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "processed-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getCopied());
        verify(hashing, never()).calculateHash(any());
        verify(copy, never()).copy(any(), any(), any(), anyString());
        verify(stateService).incrementStat("processed-session", "skipped");
    }

    @Test
    void testProcessFile_DuplicateIsSkippedAndMarked() throws Exception {
        Path source = tempDir.resolve("source-duplicate");
        Path dest = tempDir.resolve("dest-duplicate");
        Files.createDirectories(source);
        Path imagePath = source.resolve("photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate("duplicate-session", "dup-hash")).thenReturn(ValkeyResult.success(true));
        when(hashing.calculateHash(any())).thenReturn("dup-hash");
        when(stateService.incrementStat(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.STAT_INCREMENT_FAILED));
        when(stateService.markAsSkipped(anyString(), anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.SKIP_RECORD_FAILED));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "duplicate-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getCopied());
        verify(stateService).markAsSkipped("duplicate-session", "photo.jpg", "Duplicate");
        verify(copy, never()).copy(any(), any(), any(), anyString());
    }

    @Test
    void testProcessFile_StateCheckAndMutationFailuresStillCopy() throws Exception {
        Path source = tempDir.resolve("source-state-fail");
        Path dest = tempDir.resolve("dest-state-fail");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.resolveDestinationPath(any(), any(), any())).thenReturn(dest.resolve("out.jpg"));
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.PROCESSED_CHECK_FAILED));
        when(stateService.isDuplicate(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.DUPLICATE_CHECK_FAILED));
        when(stateService.markAsProcessedWithMetadata(anyString(), anyString(), anyString(),
                anyString(), anyLong(), any(), anyBoolean()))
                .thenReturn(ValkeyResult.failure(ValkeyError.PROCESSED_MARK_FAILED));
        when(stateService.updateLastProcessedFile(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.LAST_FILE_UPDATE_FAILED));
        when(stateService.incrementStat(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.STAT_INCREMENT_FAILED));
        when(stateService.updateSessionStatus(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.STATUS_UPDATE_FAILED));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "state-fail-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        assertEquals(0, stats.getErrors());
        verify(stateService).markAsProcessedWithMetadata(eq("state-fail-session"), eq("IMG_20230101_120000.jpg"),
                eq("hash"), anyString(), anyLong(), any(), eq(false));
        verify(stateService).updateLastProcessedFile("state-fail-session", "IMG_20230101_120000.jpg");
        verify(stateService).incrementStat("state-fail-session", "copied");
    }

    @Test
    void testProcessFile_NullStateResultsAreTreatedAsNoData() throws Exception {
        Path source = tempDir.resolve("source-null-state");
        Path dest = tempDir.resolve("dest-null-state");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.resolveDestinationPath(any(), any(), any())).thenReturn(dest.resolve("out.jpg"));
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(null);
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(null);
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(null);
        when(stateService.incrementStat(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.STAT_INCREMENT_FAILED));
        when(stateService.updateSessionStatus(anyString(), anyString()))
                .thenReturn(ValkeyResult.failure((ValkeyError) null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "null-state-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        assertEquals(0, stats.getErrors());
    }

    @Test
    void testProcessFile_CopySkippedPublishesAndUpdatesStat() throws Exception {
        Path source = tempDir.resolve("source-copy-skip");
        Path dest = tempDir.resolve("dest-copy-skip");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SKIPPED);
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "copy-skip-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getCopied());
        verify(stateService).incrementStat("copy-skip-session", "skipped");
        verify(eventBus).publishLog("Skipped: IMG_20230101_120000.jpg");
    }

    @Test
    void testProcessFile_SuccessWithValkeyStoresMetadataAndModifiesSource() throws Exception {
        Path source = tempDir.resolve("source-success");
        Path dest = tempDir.resolve("dest-success");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");
        String expectedHash = "hash-success";
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        Path expectedDestination = dest.resolve("2023/01/Photos/IMG_20230101_120000.jpg");
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn(expectedHash);
        when(copy.resolveDestinationPath(any(), any(), any())).thenReturn(expectedDestination);
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.markAsProcessedWithMetadata(anyString(), anyString(), anyString(),
                anyString(), anyLong(), any(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateLastProcessedFile(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(exif.harmonizeDate(any())).thenReturn(Optional.of(LocalDateTime.of(2023, 1, 1, 0, 0)));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "success-session", true, true, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        verify(exif).harmonizeDate(mediaFile);
        verify(stateService).markAsProcessedWithMetadata(eq("success-session"), eq("IMG_20230101_120000.jpg"),
                eq(expectedHash), eq(expectedDestination.toString()), eq(7L), notNull(), eq(false));
        verify(stateService).updateLastProcessedFile("success-session", "IMG_20230101_120000.jpg");
        verify(stateService).incrementStat("success-session", "copied");
        verify(eventBus).publishLog("Copied: IMG_20230101_120000.jpg");
    }

    @Test
    void testProcessFile_MetadataReadFailureFallsBackToDefaults() throws Exception {
        Path source = tempDir.resolve("source-size-fail");
        Path dest = tempDir.resolve("dest-size-fail");
        Files.createDirectories(source);
        Path imagePath = source.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 1, false)));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.resolveDestinationPath(any(), any(), any())).thenReturn(dest.resolve("out.jpg"));
        when(copy.copy(any(), any(), any(), anyString())).thenAnswer(invocation -> {
            Files.deleteIfExists(imagePath);
            return CopyResult.SUCCESS;
        });
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.markAsProcessedWithMetadata(anyString(), anyString(), anyString(),
                anyString(), anyLong(), any(), anyBoolean())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateLastProcessedFile(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "size-fail-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        verify(stateService).markAsProcessedWithMetadata(eq("size-fail-session"), anyString(), eq("hash"),
                anyString(), eq(0L), notNull(), eq(false));
    }

    @Test
    void testProcessFile_UndatedValkeySkipRecordsReason() throws Exception {
        Path source = tempDir.resolve("source-undated");
        Path dest = tempDir.resolve("dest-undated");
        Files.createDirectories(source);
        Path imagePath = source.resolve("random_photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "random_photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.empty());
        when(exif.readExifDate(any())).thenReturn(Optional.empty());
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.incrementStat(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        when(stateService.markAsSkipped(anyString(), anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.SKIP_RECORD_FAILED));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", true, false,
                "undated-session", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getSkipped());
        assertEquals(0, stats.getCopied());
        verify(stateService).markAsSkipped("undated-session", "random_photo.jpg", "Undated");
        verify(stateService).incrementStat("undated-session", "skipped");
        verify(copy, never()).copy(any(), any(), any(), anyString());
    }

    @Test
    void testProcessFile_ExifDateAndWhatsAppMetadataAreUsed() throws Exception {
        Path source = tempDir.resolve("source-exif");
        Path dest = tempDir.resolve("dest-exif");
        Files.createDirectories(source);
        Path imagePath = source.resolve("random_photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "random_photo.jpg", MediaType.PHOTO);
        LocalDateTime exifDate = LocalDateTime.of(2022, 5, 6, 12, 30);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.empty());
        when(exif.readExifDate(mediaFile)).thenReturn(Optional.of(exifDate));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "exif-session", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        verify(extractor, times(1)).extract("random_photo.jpg");
        verify(copy).copy(argThat(file -> exifDate.equals(file.dateTime()) && !file.whatsApp()),
                eq(dest), eq("undated"), eq("hash"));
    }

    @Test
    void testProcessFile_WhatsAppFilenameFlagIsPassedToCopy() throws Exception {
        Path source = tempDir.resolve("source-whatsapp");
        Path dest = tempDir.resolve("dest-whatsapp");
        Files.createDirectories(source);
        Path imagePath = source.resolve("WhatsApp_Image_20230301_120000.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, imagePath.getFileName().toString(), MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(imagePath.getFileName().toString()))
                .thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2023, 3, true)));
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "wa-session", false, false, false);

        service.synchronize(settings);

        verify(copy).copy(argThat(MediaFile::whatsApp), eq(dest), eq("undated"), eq("hash"));
    }

    @Test
    void testProcessFile_FilesystemDateFailureProducesNullDate() throws Exception {
        Path source = tempDir.resolve("source-fs-date");
        Path dest = tempDir.resolve("dest-fs-date");
        Files.createDirectories(source);
        Path imagePath = source.resolve("random_photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "random_photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(extractor.extract(anyString())).thenReturn(Optional.empty());
        when(exif.readExifDate(mediaFile)).thenAnswer(invocation -> {
            Files.deleteIfExists(imagePath);
            return Optional.empty();
        });
        when(hashing.calculateHash(any())).thenReturn("hash");
        when(copy.copy(any(), any(), any(), anyString())).thenReturn(CopyResult.SUCCESS);
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "fs-date-session", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getCopied());
        verify(copy).copy(argThat(file -> file.dateTime() == null), eq(dest), eq("undated"), eq("hash"));
    }

    @Test
    void testProcessFile_UnexpectedFailureWithoutValkeyPublishesLog() throws Exception {
        Path source = tempDir.resolve("source-unexpected");
        Path dest = tempDir.resolve("dest-unexpected");
        Files.createDirectories(source);
        Path imagePath = source.resolve("photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(hashing.calculateHash(any())).thenThrow(new RuntimeException("hash boom"));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "unexpected-session", false, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getErrors());
        verify(eventBus).publishLog("FAILED: photo.jpg - hash boom");
        verify(stateService, never()).markAsError(anyString(), anyString(), anyString());
    }

    @Test
    void testProcessFile_UnexpectedFailureWithValkeyRecordsError() throws Exception {
        Path source = tempDir.resolve("source-unexpected-vk");
        Path dest = tempDir.resolve("dest-unexpected-vk");
        Files.createDirectories(source);
        Path imagePath = source.resolve("photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(hashing.calculateHash(any())).thenThrow(new RuntimeException("hash boom"));
        when(stateService.markAsError(anyString(), anyString(), anyString()))
                .thenReturn(ValkeyResult.failure(ValkeyError.ERROR_RECORD_FAILED));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "unexpected-vk", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getErrors());
        verify(stateService).markAsError("unexpected-vk", "photo.jpg", "hash boom");
    }

    @Test
    void testProcessFile_UnexpectedFailureDuringErrorRecordingIsContained() throws Exception {
        Path source = tempDir.resolve("source-error-throw");
        Path dest = tempDir.resolve("dest-error-throw");
        Files.createDirectories(source);
        Path imagePath = source.resolve("photo.jpg");
        Files.writeString(imagePath, "content");
        MediaFile mediaFile = new MediaFile(imagePath, "photo.jpg", MediaType.PHOTO);
        when(scanner.scanToList(source)).thenReturn(List.of(mediaFile));
        when(stateService.createSession(anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn(ValkeyResult.success(null));
        when(stateService.isProcessed(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(stateService.isDuplicate(anyString(), anyString())).thenReturn(ValkeyResult.success(false));
        when(hashing.calculateHash(any())).thenThrow(new RuntimeException("hash boom"));
        when(stateService.markAsError(anyString(), anyString(), anyString()))
                .thenThrow(new RuntimeException("state write failed"));
        when(stateService.updateSessionStatus(anyString(), anyString())).thenReturn(ValkeyResult.success(null));
        SyncSettings settings = new SyncSettings(source, dest, true, "undated", false, false,
                "error-throw", true, false, false);

        SyncStatistics stats = service.synchronize(settings);

        assertEquals(1, stats.getErrors());
        verify(eventBus).publish(eq(SyncEventBus.EventType.COMPLETE), isNull(), anyString());
    }
}