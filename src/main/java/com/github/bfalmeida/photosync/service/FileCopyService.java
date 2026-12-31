package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.config.SyncProperties;
import com.github.bfalmeida.photosync.model.CopyResult;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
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

            // Atomic copy implementation: Copy to unique temp file, verify, then move atomically.
            // A unique temp name avoids collisions with stale temp files and concurrent workers.
            Path tempPath = null;
            try {
                tempPath = Files.createTempFile(destinationFolder, ".copy-", ".tmp");
                // 1. Copy to temporary file
                Files.copy(mediaFile.path(), tempPath,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);

                // 2. Verify temp file checksum against source hash
                String tempHash = hashingService.calculateHash(tempPath);
                if (!Objects.equals(sourceHash, tempHash)) {
                    LOG.error("Checksum mismatch for temp file {}. Expected {}, got {}", tempPath, sourceHash, tempHash);
                    Files.deleteIfExists(tempPath);
                    return CopyResult.ERROR;
                }

                // 3. Publish temp file under the destination name without replacing an existing file.
                // Hard-link creation fails atomically with FileAlreadyExistsException, unlike
                // rename/move which can race and overwrite on POSIX filesystems.
                try {
                    Files.createLink(destinationPath, tempPath);
                    Files.deleteIfExists(tempPath);
                    return CopyResult.SUCCESS;
                } catch (FileAlreadyExistsException e) {
                    LOG.debug("Destination already exists, skipping {}: {}", mediaFile.fileName(), e.getMessage());
                    Files.deleteIfExists(tempPath);
                    return CopyResult.SKIPPED;
                } catch (IOException | UnsupportedOperationException e) {
                    LOG.warn("Hard-link publish failed for {}. Falling back to safe-move. Error: {}",
                            tempPath, e.getMessage());
                    try {
                        safeMoveFallback(tempPath, destinationPath, sourceHash);
                    } catch (FileAlreadyExistsException collision) {
                        LOG.debug("Destination already exists, skipping {}: {}", mediaFile.fileName(), collision.getMessage());
                        Files.deleteIfExists(tempPath);
                        return CopyResult.SKIPPED;
                    }
                    return CopyResult.SUCCESS;
                }
            } catch (IOException e) {
                LOG.error("IOException during file copy for {}: {}", mediaFile.fileName(), e.getMessage());
                if (tempPath != null) {
                    try {
                        Files.deleteIfExists(tempPath);
                    } catch (IOException cleanupError) {
                        LOG.warn("Failed to clean up temp file {}: {}", tempPath, cleanupError.getMessage());
                    }
                }
                return CopyResult.ERROR;
            }

        } catch (IOException e) {
            LOG.error("Error creating directories or resolving path for {}: {}", mediaFile.fileName(), e.getMessage());
            return CopyResult.ERROR;
        }
    }

    private void safeMoveFallback(Path source, Path destination, String expectedHash) throws IOException {
        // Copy to destination without replacing any file that may have appeared concurrently
        Files.copy(source, destination, StandardCopyOption.COPY_ATTRIBUTES);
        
        // Verify destination checksum
        String destHash = hashingService.calculateHash(destination);
        if (!Objects.equals(expectedHash, destHash)) {
            Files.deleteIfExists(destination);
            throw new IOException("Safe-move verification failed: checksum mismatch for " + destination);
        }
        
        // Delete temp source
        Files.delete(source);
        LOG.info("Safe-move fallback completed successfully for {}", destination);
    }
}
