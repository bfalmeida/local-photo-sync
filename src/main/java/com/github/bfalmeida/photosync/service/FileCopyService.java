package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.config.SyncProperties;
import com.github.bfalmeida.photosync.model.CopyResult;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.Objects;

@Service
public class FileCopyService {
    private static final Logger LOG = LoggerFactory.getLogger(FileCopyService.class);

    private final HashingService hashingService;
    private final SyncProperties syncProperties;

    public FileCopyService(HashingService hashingService, SyncProperties syncProperties) {
        this.hashingService = hashingService;
        this.syncProperties = syncProperties;
    }

    /**
     * Resolves the full destination path for a media file using the configured
     * folder names. Used for both actual copies and dry-run/state metadata so
     * they always agree.
     *
     * @param mediaFile the media file to route
     * @param destinationRoot root destination directory
     * @param undatedFolder folder name for files without a date
     * @return full destination path including the sanitized filename
     */
    public Path resolveDestinationPath(MediaFile mediaFile, Path destinationRoot, String undatedFolder) {
        LocalDateTime dateTime = mediaFile.dateTime();
        Path destinationFolder;

        if (dateTime == null) {
            String folderName = (undatedFolder == null || undatedFolder.isBlank())
                    ? "undated"
                    : PathSanitizer.validateFolderName(undatedFolder);
            destinationFolder = destinationRoot.resolve(folderName);
        } else {
            int year = dateTime.getYear();
            int month = dateTime.getMonthValue();

            String folderName = mediaFile.mediaType() == MediaType.PHOTO
                    ? syncProperties.photoFolder()
                    : syncProperties.videoFolder();

            destinationFolder = destinationRoot
                    .resolve(String.valueOf(year))
                    .resolve(String.format("%02d", month))
                    .resolve(folderName);
        }

        if (mediaFile.whatsApp()) {
            destinationFolder = destinationFolder.resolve(syncProperties.whatsAppFolder());
        }

        String sanitizedFilename = PathSanitizer.sanitizeFilename(mediaFile.fileName());
        return destinationFolder.resolve(sanitizedFilename);
    }

    public CopyResult copy(MediaFile mediaFile, Path destinationRoot, String undatedFolder, String sourceHash) {
        try {
            Path destinationPath = resolveDestinationPath(mediaFile, destinationRoot, undatedFolder);
            Path destinationFolder = destinationPath.getParent();
            if (destinationFolder == null) {
                throw new IOException("Could not determine destination folder for " + destinationPath);
            }

            Files.createDirectories(destinationFolder);

            if (Files.exists(destinationPath)) {
                return CopyResult.SKIPPED;
            }

            return copyViaTempFile(mediaFile, destinationPath, destinationFolder, sourceHash);
        } catch (IOException e) {
            LOG.error("Error creating directories or resolving path for {}: {}", mediaFile.fileName(), e.getMessage());
            return CopyResult.ERROR;
        }
    }

    private CopyResult copyViaTempFile(MediaFile mediaFile, Path destinationPath,
                                       Path destinationFolder, String sourceHash) {
        Path tempPath = null;
        try {
            // Atomic copy implementation: Copy to unique temp file, verify, then move atomically.
            // A unique temp name avoids collisions with stale temp files and concurrent workers.
            tempPath = Files.createTempFile(destinationFolder, ".copy-", ".tmp");
            Files.copy(mediaFile.path(), tempPath,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);

            String tempHash = hashingService.calculateHash(tempPath);
            if (!Objects.equals(sourceHash, tempHash)) {
                LOG.error("Checksum mismatch for temp file {}. Expected {}, got {}",
                        tempPath, sourceHash, tempHash);
                return CopyResult.ERROR;
            }

            try {
                Files.move(tempPath, destinationPath,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                LOG.warn("ATOMIC_MOVE failed for {}. Falling back to safe-move. Error: {}",
                        tempPath, e.getMessage());
                safeMoveFallback(tempPath, destinationPath, sourceHash);
            }
            return CopyResult.SUCCESS;
        } catch (IOException | RuntimeException e) {
            LOG.error("Error copying file {}: {}", mediaFile.fileName(), e.getMessage());
            return CopyResult.ERROR;
        } finally {
            deleteQuietly(tempPath);
        }
    }

    void safeMoveFallback(Path source, Path destination, String expectedHash) throws IOException {
        boolean destinationWritten = false;
        try {
            Files.copy(source, destination,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            destinationWritten = true;

            String destHash = hashingService.calculateHash(destination);
            if (!Objects.equals(expectedHash, destHash)) {
                throw new IOException("Safe-move verification failed: checksum mismatch for " + destination);
            }
            LOG.info("Safe-move fallback completed successfully for {}", destination);
        } catch (IOException | RuntimeException e) {
            if (destinationWritten) {
                deleteQuietly(destination);
            }
            if (e instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Safe-move failed for " + destination, e);
        } finally {
            deleteQuietly(source);
        }
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException cleanupError) {
            LOG.warn("Failed to clean up temp file {}: {}", path, cleanupError.getMessage());
        }
    }
}
