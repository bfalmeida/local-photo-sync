package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.model.CopyResult;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.SyncStatistics;
import com.github.bfalmeida.photosync.model.SyncSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class SyncService {
    private static final Logger log = LoggerFactory.getLogger(SyncService.class);

    private final MediaFileScanner mediaFileScanner;
    private final FilenameDateExtractor filenameDateExtractor;
    private final ExifMetadataService exifMetadataService;
    private final FileCopyService fileCopyService;
    private final SyncStateRepository stateRepository;
    private final HashingService hashingService;
    private final int threadCount;
    private final SyncEventBus eventBus;

    @SuppressWarnings("EI_EXPOSE_REP2")
    public SyncService(MediaFileScanner mediaFileScanner,
                      FilenameDateExtractor filenameDateExtractor,
                      ExifMetadataService exifMetadataService,
                      FileCopyService fileCopyService,
                      SyncStateRepository stateRepository,
                      HashingService hashingService,
                      SyncEventBus eventBus,
                      @Value("${sync.threads:4}") int threadCount) {
        this.mediaFileScanner = mediaFileScanner;
        this.filenameDateExtractor = filenameDateExtractor;
        this.exifMetadataService = exifMetadataService;
        this.fileCopyService = fileCopyService;
        this.stateRepository = stateRepository;
        this.hashingService = hashingService;
        this.eventBus = eventBus;
        this.threadCount = threadCount;
    }

    public SyncStatistics synchronize(SyncSettings settings) {
        SyncStatistics stats = new SyncStatistics();

        try {
            if (settings.clearState() && settings.useValkey()) {
                log.info("Clearing sync state as requested.");
                ValkeyResult<Void> flushResult = stateRepository.flushDb();
                if (flushResult.isFailure()) {
                    log.warn("Failed to flush state: {}", flushResult.getError().getMessage());
                }
            }

            if (!Files.exists(settings.source())) {
                log.warn("Source folder does not exist: {}", settings.source());
                eventBus.publish(SyncEventBus.EventType.ERROR, null, "Source folder does not exist: " + settings.source());
                return stats;
            }

            if (settings.useValkey()) {
                ValkeyResult<Void> sessionResult = stateRepository.createSession(
                    settings.sessionId(), settings.source().toString(), settings.destination().toString(),
                    settings.resumeSession());
                if (sessionResult.isFailure()) {
                    log.warn("Failed to create session: {}", sessionResult.getError().getMessage());
                    eventBus.publish(SyncEventBus.EventType.ERROR, null, "Failed to initialize state: " + sessionResult.getError().getMessage());
                }
                if (settings.resumeSession()) {
                    log.info("Resuming session: {}", settings.sessionId());
                }
            }

            ThreadPoolExecutor executor = new ThreadPoolExecutor(
                threadCount, threadCount, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(1000),
                new ThreadPoolExecutor.CallerRunsPolicy()
            );

            try {
                var mediaFiles = mediaFileScanner.scanToList(settings.source());
                int totalFiles = mediaFiles.size();
                AtomicInteger processedCount = new AtomicInteger(0);
                List<Future<?>> futures = new ArrayList<>();

                eventBus.publishLog("Scanning complete. Found " + totalFiles + " files.");

                for (MediaFile file : mediaFiles) {
                    futures.add(executor.submit(() -> {
                        processFile(file, settings, stats);

                        int current = processedCount.incrementAndGet();
                        int percent = (int) ((current * 100L) / totalFiles);
                        eventBus.publishProgress(percent, stats.getCopied(), stats.getSkipped(), stats.getErrors());
                    }));
                }

                // Wait for all tasks to complete before shutdown - prevents race condition
                for (Future<?> future : futures) {
                    try {
                        future.get(2, TimeUnit.HOURS);
                    } catch (TimeoutException e) {
                        log.error("Task timed out after 2 hours", e);
                    } catch (ExecutionException e) {
                        log.error("Task failed with exception", e.getCause());
                    }
                }
            } finally {
                executor.shutdown();
                if (!executor.awaitTermination(1, TimeUnit.HOURS)) {
                    log.warn("Executor did not terminate within 1 hour. Forcing shutdown.");
                    executor.shutdownNow();
                }
            }

            if (settings.useValkey()) {
                ValkeyResult<Void> statusResult = stateRepository.updateSessionStatus(settings.sessionId(), "COMPLETED");
                if (statusResult.isFailure()) {
                    log.warn("Failed to update session status: {}", statusResult.getError().getMessage());
                }
            }
            eventBus.publish(SyncEventBus.EventType.COMPLETE, null,
                String.format("Sync finished. Copied: %d, Skipped: %d, Errors: %d",
                stats.getCopied(), stats.getSkipped(), stats.getErrors()));
        } catch (IOException | InterruptedException e) {
            log.error("Error during synchronization: {}", e.getMessage());
            stats.incrementErrors();
            eventBus.publish(SyncEventBus.EventType.ERROR, null, "Critical error: " + e.getMessage());
        }

        return stats;
    }

    private void processFile(MediaFile file, SyncSettings settings, SyncStatistics stats) {
        try {
            // Defensive check: file may have been deleted/moved after scanning (race condition)
            if (file == null || file.path() == null || !Files.exists(file.path())) {
                String fileName = file != null ? file.fileName() : "unknown";
                log.warn("Skipping file that no longer exists: {}", fileName);
                stats.incrementSkipped();
                return;
            }

            stats.incrementFound();

            String relativePath = settings.source().relativize(file.path()).toString();
            if (settings.useValkey()) {
                ValkeyResult<Boolean> processedResult = stateRepository.isProcessed(settings.sessionId(), relativePath);
                if (processedResult.isFailure()) {
                    log.warn("Valkey error checking processed status: {}", processedResult.getError().getMessage());
                } else if (Boolean.TRUE.equals(processedResult.getValue())) {
                    log.debug("Skipping already synced file: {}", file.fileName());
                    stats.incrementSkipped();
                    if (settings.useValkey()) {
                        ValkeyResult<Void> statResult = stateRepository.incrementStat(settings.sessionId(), "skipped");
                        if (statResult.isFailure()) {
                            log.warn("Failed to increment stat: {}", statResult.getError().getMessage());
                        }
                    }
                    return;
                }
            }

            String fileHash = hashingService.calculateHash(file.path());
            if (settings.useValkey()) {
                ValkeyResult<Boolean> duplicateResult = stateRepository.isDuplicate(settings.sessionId(), fileHash);
                if (duplicateResult.isFailure()) {
                    log.warn("Valkey error checking duplicate: {}", duplicateResult.getError().getMessage());
                } else if (Boolean.TRUE.equals(duplicateResult.getValue())) {
                    log.debug("Skipping duplicate file: {}", file.fileName());
                    stats.incrementSkipped();
                    if (settings.useValkey()) {
                        ValkeyResult<Void> statResult = stateRepository.incrementStat(settings.sessionId(), "skipped");
                        if (statResult.isFailure()) {
                            log.warn("Failed to increment stat: {}", statResult.getError().getMessage());
                        }
                        ValkeyResult<Void> skipResult = stateRepository.markAsSkipped(settings.sessionId(), relativePath, "Duplicate");
                        if (skipResult.isFailure()) {
                            log.warn("Failed to mark as skipped: {}", skipResult.getError().getMessage());
                        }
                    }
                    return;
                }
            }

            LocalDateTime dateTime = resolveDate(file);
            boolean isWhatsApp = false;

            Optional<FilenameDateExtractor.DateInfo> filenameDateOpt = filenameDateExtractor.extract(file.fileName());
            if (filenameDateOpt.isPresent()) {
                isWhatsApp = filenameDateOpt.get().whatsApp();
            }

            if (dateTime == null) {
                if (settings.skipUndated()) {
                    log.debug("Skipping undated file: {}", file.fileName());
                    stats.incrementSkipped();
                    if (settings.useValkey()) {
                        ValkeyResult<Void> statResult = stateRepository.incrementStat(settings.sessionId(), "skipped");
                        if (statResult.isFailure()) {
                            log.warn("Failed to increment stat: {}", statResult.getError().getMessage());
                        }
                        ValkeyResult<Void> skipResult = stateRepository.markAsSkipped(settings.sessionId(), relativePath, "Undated");
                        if (skipResult.isFailure()) {
                            log.warn("Failed to mark as skipped: {}", skipResult.getError().getMessage());
                        }
                    }
                    return;
                }
            }

            Path destinationPath = determineDestinationPath(file, dateTime, settings.destination(), settings.undatedFolder());

            if (settings.execute()) {
                MediaFile fileWithDate = new MediaFile(file.path(), file.fileName(), file.mediaType(), dateTime, isWhatsApp);
                CopyResult result = fileCopyService.copy(fileWithDate, settings.destination(), settings.undatedFolder(), fileHash);

                if (result == CopyResult.SUCCESS) {
                    if (settings.modifySource()) {
                        exifMetadataService.harmonizeDate(file);
                    }
                    stats.incrementCopied();
                    
                    // Collect enhanced metadata
                    long fileSize = 0;
                    try {
                        fileSize = Files.size(file.path());
                    } catch (Exception ignored) {}
                    
                    Long createdDateTime = null;
                    try {
                        if (dateTime != null) {
                            createdDateTime = dateTime.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                        }
                    } catch (Exception ignored) {}
                    
                    if (settings.useValkey()) {
                        ValkeyResult<Void> processedResult = stateRepository.markAsProcessedWithMetadata(
                            settings.sessionId(), relativePath, fileHash,
                            destinationPath.toString(), fileSize, createdDateTime, false);
                        if (processedResult.isFailure()) {
                            log.warn("Failed to mark as processed: {}", processedResult.getError().getMessage());
                        }
                        ValkeyResult<Void> lastFileResult = stateRepository.updateLastProcessedFile(settings.sessionId(), relativePath);
                        if (lastFileResult.isFailure()) {
                            log.warn("Failed to update last file: {}", lastFileResult.getError().getMessage());
                        }
                        ValkeyResult<Void> statResult = stateRepository.incrementStat(settings.sessionId(), "copied");
                        if (statResult.isFailure()) {
                            log.warn("Failed to increment stat: {}", statResult.getError().getMessage());
                        }
                    }
                    eventBus.publishLog("Copied: " + file.fileName());
                } else if (result == CopyResult.SKIPPED) {

                    stats.incrementSkipped();
                    if (settings.useValkey()) {
                        ValkeyResult<Void> statResult = stateRepository.incrementStat(settings.sessionId(), "skipped");
                        if (statResult.isFailure()) {
                            log.warn("Failed to increment stat: {}", statResult.getError().getMessage());
                        }
                    }
                    eventBus.publishLog("Skipped: " + file.fileName());
                } else {
                    stats.incrementErrors();
                    if (settings.useValkey()) {
                        ValkeyResult<Void> statResult = stateRepository.incrementStat(settings.sessionId(), "errors");
                        if (statResult.isFailure()) {
                            log.warn("Failed to increment stat: {}", statResult.getError().getMessage());
                        }
                    }
                    eventBus.publishLog("Error: " + file.fileName());
                }
            } else {
                // Dry-run mode: persist state without executing copy
                // Still compute destination path for metadata tracking
                Path destPath = determineDestinationPath(file, dateTime, settings.destination(), settings.undatedFolder());
                
                // Collect enhanced metadata
                long fileSize = 0;
                try {
                    fileSize = Files.size(file.path());
                } catch (Exception ignored) {}
                
                Long createdDateTime = null;
                try {
                    if (dateTime != null) {
                        createdDateTime = dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    }
                } catch (Exception ignored) {}
                
                if (settings.useValkey()) {
                    ValkeyResult<Void> processedResult = stateRepository.markAsProcessedWithMetadata(
                        settings.sessionId(), relativePath, fileHash,
                        destPath.toString(), fileSize, createdDateTime, false);
                    if (processedResult.isFailure()) {
                        log.warn("Failed to mark dry-run as processed: {}", processedResult.getError().getMessage());
                    }
                }
                stats.incrementCopied();
            }
        } catch (Exception e) {
            stats.incrementErrors();
            String fileName = file != null ? file.fileName() : "unknown";
            log.error("CRITICAL FAILURE copying file {}: {}", fileName, e.getMessage(), e);
            eventBus.publishLog("FAILED: " + fileName + " - " + e.getMessage());

            // Defensive: handle null file or null path in error handler
            try {
                String relativePath = settings.source().relativize(file != null && file.path() != null ? file.path() : Path.of("unknown")).toString();
                if (settings.useValkey()) {
                    ValkeyResult<Void> errorResult = stateRepository.markAsError(settings.sessionId(), relativePath, e.getMessage());
                    if (errorResult.isFailure()) {
                        log.warn("Failed to mark error in Valkey: {}", errorResult.getError().getMessage());
                    }
                }
            } catch (Exception relEx) {
                log.warn("Could not compute relative path for error reporting: {}", relEx.getMessage());
            }
        }
    }

    private Path determineDestinationPath(MediaFile file, LocalDateTime dateTime, Path destinationRoot, String undatedFolder) {
        String folderName = (undatedFolder == null || undatedFolder.isEmpty()) ? "undated" : undatedFolder;
        String typeFolder;
        switch (file.mediaType()) {
            case PHOTO -> typeFolder = "Photos";
            case VIDEO -> typeFolder = "Videos";
            case UNKNOWN -> typeFolder = "Videos";  // UNKNOWN extensions default to Videos
            default -> typeFolder = "Videos";
        }

        // Sanitize filename to prevent path traversal attacks
        String sanitizedFilename = PathSanitizer.sanitizeFilename(file.fileName());

        if (dateTime == null) {
            return destinationRoot.resolve(folderName).resolve(sanitizedFilename);
        }

        int year = dateTime.getYear();
        int month = dateTime.getMonthValue();

        Path path = destinationRoot.resolve(String.valueOf(year))
                                  .resolve(String.format("%02d", month))
                                  .resolve(typeFolder);

        if (file.whatsApp()) {
            path = path.resolve("WhatsApp");
        }

        return path.resolve(sanitizedFilename);
    }

    private LocalDateTime resolveDate(MediaFile mediaFile) {
        Optional<FilenameDateExtractor.DateInfo> filenameDateOpt = filenameDateExtractor.extract(mediaFile.fileName());
        if (filenameDateOpt.isPresent()) {
            FilenameDateExtractor.DateInfo info = filenameDateOpt.get();
            return LocalDateTime.of(info.year(), info.month(), 1, 0, 0, 0);
        }
        Optional<LocalDateTime> exifDate = exifMetadataService.readExifDate(mediaFile);
        if (exifDate.isPresent()) {
            return exifDate.get();
        }
        try {
            BasicFileAttributes attrs = Files.readAttributes(mediaFile.path(), BasicFileAttributes.class);
            Instant instant = attrs.creationTime().toInstant();
            return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        } catch (IOException e) {
            log.warn("Could not read filesystem attributes for {}: {}", mediaFile.fileName(), e.getMessage());
        }
        return null;
    }
}