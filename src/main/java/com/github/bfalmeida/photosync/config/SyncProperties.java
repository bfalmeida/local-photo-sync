package com.github.bfalmeida.photosync.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties for synchronization behavior.
 *
 * @param threads number of worker threads used during a sync
 * @param photoFolder destination folder name for photos
 * @param videoFolder destination folder name for videos
 * @param whatsAppFolder destination folder name for WhatsApp media
 * @param taskTimeoutMinutes maximum wait time per file task before timing out
 */
@ConfigurationProperties(prefix = "sync")
public record SyncProperties(
        @DefaultValue("4") int threads,
        @DefaultValue("Photos") String photoFolder,
        @DefaultValue("Videos") String videoFolder,
        @DefaultValue("WhatsApp") String whatsAppFolder,
        @DefaultValue("120") int taskTimeoutMinutes) {

    /**
     * Validates configuration values on construction.
     */
    public SyncProperties {
        if (threads <= 0) {
            throw new IllegalArgumentException("sync.threads must be positive");
        }
        photoFolder = validateFolderName(photoFolder, "sync.photo-folder");
        videoFolder = validateFolderName(videoFolder, "sync.video-folder");
        whatsAppFolder = validateFolderName(whatsAppFolder, "sync.whatsapp-folder");
        if (taskTimeoutMinutes <= 0) {
            throw new IllegalArgumentException("sync.task-timeout-minutes must be positive");
        }
    }

    private static String validateFolderName(String folder, String propertyName) {
        if (folder == null || folder.isBlank()) {
            throw new IllegalArgumentException(propertyName + " must not be blank");
        }
        String trimmed = folder.trim();
        if (trimmed.equals(".") || trimmed.equals("..")
                || trimmed.contains("/") || trimmed.contains("\\")) {
            throw new IllegalArgumentException(
                    propertyName + " must be a single safe folder name: '" + folder + "'");
        }
        return trimmed;
    }
}
