package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.config.SyncProperties;
import com.github.bfalmeida.photosync.model.CopyResult;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.SyncSettings;
import com.github.bfalmeida.photosync.model.SyncStatistics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

@Service
public class SyncService {
    private static final Logger LOG = LoggerFactory.getLogger(SyncService.class);

    private final MediaFileScanner mediaFileScanner;
    private final FilenameDateExtractor filenameDateExtractor;
    private final ExifMetadataService exifMetadataService;
    private final FileCopyService fileCopyService;
    private final SyncStateRepository stateRepository;
    private final HashingService hashingService;
    private final SyncEventBus eventBus;
    private final SyncProperties syncProperties;

    @SuppressWarnings("EI_EXPOSE_REP2")
    public SyncService(MediaFileScanner mediaFileScanner,
                      FilenameDateExtractor filenameDateExtractor,
                      ExifMetadataService exifMetadataService,
                      FileCopyService fileCopyService,
                      SyncStateRepository stateRepository,
                      HashingService hashingService,
                      SyncEventBus eventBus,
                      SyncProperties syncProperties) {
        this.mediaFileScanner = mediaFileScanner;
        this.filenameDateExtractor = filenameDateExtractor;
        this.exifMetadataService = exifMetadataService;
        this.fileCopyService = fileCopyService;
        this.stateRepository = stateRepository;
        this.hashingService = hashingService;
        this.eventBus = eventBus;
        this.syncProperties = syncProperties;
    }

    public SyncStatistics synchronize(SyncSettings settings) {
        SyncStatistics stats = new SyncStatistics();

        try {
            clearStateIfRequested(settings);
            if (!validateSource(settings)) {
                return stats;
            }
            initializeSession(settings);
            executeSync(settings, stats);
            completeSession(settings);
            eventBus.publish(SyncEventBus.EventType.COMPLETE, null,
                String.format("Sync finished. Copied: %d, Skipped: %d, Errors: %d",
                stats.getCopied(), stats.getSkipped(), stats.getErrors()));
        } catch (IOException | InterruptedException e) {
            handleCriticalError(e, stats);
        }

        return stats;
    }

    private void clearStateIfRequested(SyncSettings settings) {
        if (settings.clearState() && settings.useValkey()) {
            LOG.info("Clearing sync state as requested.");
            stateCall("flush state", stateRepository::flushDb);
        }
    }

    private boolean validateSource(SyncSettings settings) {
        if (!Files.exists(settings.source())) {
            LOG.warn("Source folder does not exist: {}", settings.source());
            eventBus.publish(SyncEventBus.EventType.ERROR, null,
                    "Source folder does not exist: " + settings.source());
            return false;
        }
        return true;
    }

    private void initializeSession(SyncSettings settings) {
        if (!settings.useValkey()) {
            return;
        }
        ValkeyResult<Void> sessionResult = stateCall("create session", () -> stateRepository.createSession(
                settings.sessionId(), settings.source().toString(), settings.destination().toString(),
                settings.resumeSession()));
        if (isFailure(sessionResult)) {
            eventBus.publish(SyncEventBus.EventType.ERROR, null,
                    "Failed to initialize state: " + errorMessage(sessionResult));
        }
        if (settings.resumeSession()) {
            LOG.info("Resuming session: {}", settings.sessionId());
        }
    }

    private void executeSync(SyncSettings settings, SyncStatistics stats) throws IOException, InterruptedException {
        int threadCount = syncProperties.threads();
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
            threadCount, threadCount, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(1000),
            new ThreadPoolExecutor.CallerRunsPolicy()
        );

        try {
            List<MediaFile> mediaFiles = mediaFileScanner.scanToList(settings.source());
            AtomicInteger processedCount = new AtomicInteger(0);
            List<Future<?>> futures = new ArrayList<>();

            eventBus.publishLog("Scanning complete. Found " + mediaFiles.size() + " files.");

            for (MediaFile file : mediaFiles) {
                futures.add(executor.submit(() -> {
                    processFile(file, settings, stats);

                    int current = processedCount.incrementAndGet();
                    int percent = (int) (current * 100L / mediaFiles.size());
                    eventBus.publishProgress(percent, stats.getCopied(), stats.getSkipped(), stats.getErrors());
                }));
            }

            waitForTasks(futures);
        } finally {
            shutdownExecutor(executor);
        }
    }

    private void waitForTasks(List<Future<?>> futures) throws InterruptedException {
        for (Future<?> future : futures) {
            try {
                future.get(syncProperties.taskTimeoutMinutes(), TimeUnit.MINUTES);
            } catch (TimeoutException e) {
                future.cancel(true);
                LOG.error("Task timed out after {} minutes", syncProperties.taskTimeoutMinutes(), e);
            } catch (ExecutionException e) {
                LOG.error("Task failed with exception", e.getCause());
            }
        }
    }

    private void shutdownExecutor(ThreadPoolExecutor executor) throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(1, TimeUnit.HOURS)) {
            LOG.warn("Executor did not terminate within 1 hour. Forcing shutdown.");
            executor.shutdownNow();
        }
    }

    private void completeSession(SyncSettings settings) {
        if (settings.useValkey()) {
            stateCall("update session status",
                    () -> stateRepository.updateSessionStatus(settings.sessionId(), "COMPLETED"));
        }
    }

    private void handleCriticalError(Exception e, SyncStatistics stats) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        LOG.error("Error during synchronization: {}", e.getMessage());
        stats.incrementErrors();
        eventBus.publish(SyncEventBus.EventType.ERROR, null, "Critical error: " + e.getMessage());
    }

    private void processFile(MediaFile file, SyncSettings settings, SyncStatistics stats) {
        try {
            if (isMissingFile(file)) {
                skipVanishedFile(file, stats);
                return;
            }

            stats.incrementFound();
            String relativePath = settings.source().relativize(file.path()).toString();

            if (skipIfProcessed(file, settings, stats, relativePath)) {
                return;
            }

            String fileHash = hashingService.calculateHash(file.path());
            if (skipIfDuplicate(file, fileHash, settings, stats, relativePath)) {
                return;
            }

            ResolvedMetadata metadata = resolveMetadata(file, settings.skipUndated());
            if (metadata.dateTime() == null && settings.skipUndated()) {
                skipUndatedFile(file, settings, stats, relativePath);
                return;
            }

            MediaFile fileWithDate = new MediaFile(
                    file.path(), file.fileName(), file.mediaType(), metadata.dateTime(), metadata.whatsApp());
            Path destinationPath = fileCopyService.resolveDestinationPath(
                    fileWithDate, settings.destination(), settings.undatedFolder());

            if (settings.execute()) {
                CopyResult result = fileCopyService.copy(
                        fileWithDate, settings.destination(), settings.undatedFolder(), fileHash);
                handleCopyResult(file, metadata.dateTime(), result, destinationPath, fileHash,
                        settings, stats, relativePath);
            } else {
                // Dry-run mode must not mark files as processed, otherwise a later
                // --execute run with Valkey enabled would skip every previewed file.
                stats.incrementCopied();
            }
        } catch (Exception e) {
            handleUnexpectedFailure(file, settings, stats, e);
        }
    }

    private boolean isMissingFile(MediaFile file) {
        return file == null || file.path() == null || !Files.exists(file.path());
    }

    private void skipVanishedFile(MediaFile file, SyncStatistics stats) {
        String fileName = file != null ? file.fileName() : "unknown";
        LOG.warn("Skipping file that no longer exists: {}", fileName);
        stats.incrementSkipped();
    }

    private boolean skipIfProcessed(MediaFile file, SyncSettings settings,
                                    SyncStatistics stats, String relativePath) {
        if (!settings.useValkey()) {
            return false;
        }
        Optional<Boolean> processed = queryState("check processed status",
                () -> stateRepository.isProcessed(settings.sessionId(), relativePath));
        if (!Boolean.TRUE.equals(processed.orElse(false))) {
            return false;
        }
        LOG.debug("Skipping already synced file: {}", file.fileName());
        stats.incrementSkipped();
        incrementStat(settings, "skipped");
        return true;
    }

    private boolean skipIfDuplicate(MediaFile file, String fileHash, SyncSettings settings,
                                    SyncStatistics stats, String relativePath) {
        if (!settings.useValkey()) {
            return false;
        }
        Optional<Boolean> duplicate = queryState("check duplicate",
                () -> stateRepository.isDuplicate(settings.sessionId(), fileHash));
        if (!Boolean.TRUE.equals(duplicate.orElse(false))) {
            return false;
        }
        LOG.debug("Skipping duplicate file: {}", file.fileName());
        stats.incrementSkipped();
        incrementStat(settings, "skipped");
        mutateState("mark file as skipped",
                () -> stateRepository.markAsSkipped(settings.sessionId(), relativePath, "Duplicate"));
        return true;
    }

    private void skipUndatedFile(MediaFile file, SyncSettings settings,
                                 SyncStatistics stats, String relativePath) {
        LOG.debug("Skipping undated file: {}", file.fileName());
        stats.incrementSkipped();
        incrementStat(settings, "skipped");
        mutateState("mark file as skipped",
                () -> stateRepository.markAsSkipped(settings.sessionId(), relativePath, "Undated"));
    }

    private void handleCopyResult(MediaFile sourceFile, LocalDateTime dateTime, CopyResult result,
                                  Path destinationPath, String fileHash, SyncSettings settings,
                                  SyncStatistics stats, String relativePath) {
        if (result == CopyResult.SUCCESS) {
            handleCopySuccess(sourceFile, dateTime, settings, stats,
                    destinationPath, fileHash, relativePath);
        } else if (result == CopyResult.SKIPPED) {
            stats.incrementSkipped();
            incrementStat(settings, "skipped");
            eventBus.publishLog("Skipped: " + sourceFile.fileName());
        } else {
            stats.incrementErrors();
            incrementStat(settings, "errors");
            mutateState("mark file as error",
                    () -> stateRepository.markAsError(
                            settings.sessionId(), relativePath, "File copy failed"));
            eventBus.publishLog("Error: " + sourceFile.fileName());
        }
    }

    private void handleCopySuccess(MediaFile sourceFile, LocalDateTime dateTime, SyncSettings settings,
                                   SyncStatistics stats, Path destinationPath, String fileHash,
                                   String relativePath) {
        if (settings.modifySource()) {
            exifMetadataService.harmonizeDate(sourceFile);
        }
        stats.incrementCopied();

        long fileSize = readFileSize(sourceFile);
        Long createdDateTime = toEpochMillis(dateTime);
        if (settings.useValkey()) {
            mutateState("mark file as processed",
                    () -> stateRepository.markAsProcessedWithMetadata(
                            settings.sessionId(), relativePath, fileHash,
                            destinationPath.toString(), fileSize, createdDateTime, false));
            mutateState("update last processed file",
                    () -> stateRepository.updateLastProcessedFile(settings.sessionId(), relativePath));
            incrementStat(settings, "copied");
        }
        eventBus.publishLog("Copied: " + sourceFile.fileName());
    }

    private long readFileSize(MediaFile file) {
        try {
            return Files.size(file.path());
        } catch (Exception e) {
            LOG.debug("Could not read file size for {}: {}", file.fileName(), e.getMessage());
            return 0L;
        }
    }

    private Long toEpochMillis(LocalDateTime dateTime) {
        if (dateTime == null) {
            return null;
        }
        try {
            return dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (Exception e) {
            LOG.debug("Could not convert date {} to epoch milliseconds: {}", dateTime, e.getMessage());
            return null;
        }
    }

    private ResolvedMetadata resolveMetadata(MediaFile file, boolean skipUndated) {
        Optional<FilenameDateExtractor.DateInfo> filenameDate = filenameDateExtractor.extract(file.fileName());
        if (filenameDate.isPresent()) {
            FilenameDateExtractor.DateInfo info = filenameDate.get();
            return new ResolvedMetadata(
                    LocalDateTime.of(info.year(), info.month(), 1, 0, 0, 0), info.whatsApp());
        }
        Optional<LocalDateTime> exifDate = exifMetadataService.readExifDate(file);
        if (exifDate.isPresent()) {
            return new ResolvedMetadata(exifDate.get(), false);
        }
        if (skipUndated) {
            return new ResolvedMetadata(null, false);
        }
        return new ResolvedMetadata(readFilesystemDate(file), false);
    }

    private LocalDateTime readFilesystemDate(MediaFile file) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(file.path(), BasicFileAttributes.class);
            Instant instant = attrs.creationTime().toInstant();
            return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        } catch (IOException e) {
            LOG.warn("Could not read filesystem attributes for {}: {}", file.fileName(), e.getMessage());
            return null;
        }
    }

    private void handleUnexpectedFailure(MediaFile file, SyncSettings settings,
                                         SyncStatistics stats, Exception e) {
        stats.incrementErrors();
        String fileName = file != null ? file.fileName() : "unknown";
        LOG.error("CRITICAL FAILURE copying file {}: {}", fileName, e.getMessage(), e);
        eventBus.publishLog("FAILED: " + fileName + " - " + e.getMessage());

        if (!settings.useValkey()) {
            return;
        }
        try {
            Path filePath = file != null && file.path() != null ? file.path() : Path.of("unknown");
            String relativePath = settings.source().relativize(filePath).toString();
            mutateState("mark file as error",
                    () -> stateRepository.markAsError(
                            settings.sessionId(), relativePath, e.getMessage()));
        } catch (Exception relEx) {
            LOG.warn("Could not compute relative path for error reporting: {}", relEx.getMessage());
        }
    }

    private void incrementStat(SyncSettings settings, String statName) {
        if (settings.useValkey()) {
            mutateState("increment " + statName + " stat",
                    () -> stateRepository.incrementStat(settings.sessionId(), statName));
        }
    }

    private <T> Optional<T> queryState(String action, Supplier<ValkeyResult<T>> operation) {
        ValkeyResult<T> result = stateCall(action, operation);
        if (isFailure(result)) {
            return Optional.empty();
        }
        return result == null ? Optional.empty() : Optional.ofNullable(result.getValue());
    }

    private void mutateState(String action, Supplier<ValkeyResult<Void>> operation) {
        stateCall(action, operation);
    }

    private <T> ValkeyResult<T> stateCall(String action, Supplier<ValkeyResult<T>> operation) {
        ValkeyResult<T> result = operation.get();
        if (isFailure(result)) {
            LOG.warn("Failed to {}: {}", action, errorMessage(result));
        }
        return result;
    }

    private boolean isFailure(ValkeyResult<?> result) {
        return result != null && result.isFailure();
    }

    private String errorMessage(ValkeyResult<?> result) {
        return result.getError() != null ? result.getError().getMessage() : "unknown error";
    }

    private record ResolvedMetadata(LocalDateTime dateTime, boolean whatsApp) {
    }
}
