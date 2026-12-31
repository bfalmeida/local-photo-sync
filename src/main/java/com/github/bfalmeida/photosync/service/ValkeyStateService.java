package com.github.bfalmeida.photosync.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@ConditionalOnProperty(name = "valkey.enabled", havingValue = "true", matchIfMissing = true)
public class ValkeyStateService implements SyncStateRepository {
    private static final Logger log = LoggerFactory.getLogger(ValkeyStateService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final int SCAN_COUNT = 100;
    private final StringRedisTemplate redisTemplate;
    // Configurable namespace - initialized via @Value, defaults to "local-photo-sync:"
    private String rootPrefix = "local-photo-sync:";

    @Value("${valkey.host:127.0.0.1}")
    private String host = "127.0.0.1";

    @Value("${valkey.port:6379}")
    private int port = 6379;

    @SuppressWarnings("PMD.UnusedPrivateMethod") // Invoked by Spring via @Value setter injection
    @Value("${valkey.namespace:local-photo-sync:}")
    private void setRootPrefix(String namespace) {
        this.rootPrefix = namespace;
    }

    public ValkeyStateService(StringRedisTemplate redisTemplate) {
        if (redisTemplate == null) {
            throw new IllegalArgumentException("redisTemplate must not be null");
        }
        this.redisTemplate = redisTemplate;
    }

    @PostConstruct
    void logInitialization() {
        log.info("Valkey state service initialized using Spring Data Redis with namespace: {}, host: {}, port: {}",
                rootPrefix, host, port);
    }

    @Override
    public ValkeyResult<Boolean> ping() {
        try {
            String result = redisTemplate.execute((org.springframework.data.redis.core.RedisCallback<String>) connection -> connection.ping());
            return ValkeyResult.success("PONG".equalsIgnoreCase(result));
        } catch (Exception e) {
            log.error("Redis ping failed: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.CONNECTION_FAILED);
        }
    }

    @Override
    public ValkeyResult<Void> createSession(String sessionId, String sourcePath, String destinationPath) {
        return createSession(sessionId, sourcePath, destinationPath, false);
    }

    /**
     * Creates or resumes a session.
     * @param append If true, resume existing session without overwriting
     */
    public ValkeyResult<Void> createSession(String sessionId, String sourcePath, String destinationPath, boolean append) {
        try {
            String key = rootPrefix + "session:" + sessionId;
            Boolean hasKey = redisTemplate.hasKey(key);
            if (append && Boolean.TRUE.equals(hasKey)) {
                // Resume existing session - update status to RESUMED
                redisTemplate.opsForHash().put(key, "status", "RESUMED");
                redisTemplate.opsForHash().put(key, "resumeTime", String.valueOf(System.currentTimeMillis()));
                log.info("Session resumed: {}", sessionId);
                return ValkeyResult.success(null);
            }
            
            Map<String, String> fields = Map.of(
                "source", sourcePath,
                "destination", destinationPath,
                "status", "STARTED",
                "startTime", String.valueOf(System.currentTimeMillis())
            );
            redisTemplate.opsForHash().putAll(key, fields);
            log.debug("Session created: {}", sessionId);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error creating session in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.SESSION_CREATE_FAILED);
        }
    }

    @Override
    public ValkeyResult<Boolean> isProcessed(String sessionId, String relativePath) {
        try {
            String key = rootPrefix + "session:" + sessionId + ":processed";
            return ValkeyResult.success(Boolean.TRUE.equals(redisTemplate.opsForHash().hasKey(key, relativePath)));
        } catch (Exception e) {
            log.error("Error checking processed status in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.PROCESSED_CHECK_FAILED);
        }
    }

    @Override
    public ValkeyResult<Void> markAsProcessed(String sessionId, String relativePath, String fileHash) {
        return markAsProcessedWithMetadata(sessionId, relativePath, fileHash, null, null, null, false);
    }

    @Override
    public ValkeyResult<Void> markAsProcessedWithMetadata(String sessionId, String relativePath, 
                                                            String fileHash, String destinationPath,
                                                            Long fileSize, Long createdDateTime, boolean modifiedAfterTransfer) {
        return markAsProcessed(sessionId, relativePath, fileHash, destinationPath, fileSize, createdDateTime, modifiedAfterTransfer);
    }

    /**
     * Enhanced markAsProcessed with full file metadata.
     * Stores: destinationPath, fileSize, createdDateTime, movedDateTime, modifiedAfterTransfer
     */
    private ValkeyResult<Void> markAsProcessed(String sessionId, String relativePath, 
                                             String fileHash, String destinationPath, 
                                             Long fileSize, Long createdDateTime, boolean modifiedAfterTransfer) {
        try {
            String processedKey = rootPrefix + "session:" + sessionId + ":processed";
            String hashKey = rootPrefix + "session:" + sessionId + ":hashes";
            
            long movedTime = System.currentTimeMillis();
            
            String metadata = buildMetadataJson(fileHash, destinationPath, fileSize,
                    createdDateTime, modifiedAfterTransfer, movedTime);
            redisTemplate.opsForHash().put(processedKey, relativePath, metadata);
            redisTemplate.opsForSet().add(hashKey, fileHash);
            
            log.debug("Marked as processed: {} with metadata", relativePath);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error marking processed in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.PROCESSED_MARK_FAILED);
        }
    }

    private String buildMetadataJson(String fileHash, String destinationPath, Long fileSize,
                                     Long createdDateTime, boolean modifiedAfterTransfer, long movedTime) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("hash", fileHash);
        metadata.put("movedAt", movedTime);
        if (destinationPath != null) {
            metadata.put("destination", destinationPath);
        }
        if (fileSize != null) {
            metadata.put("size", fileSize);
        }
        if (createdDateTime != null) {
            metadata.put("createdAt", createdDateTime);
        }
        metadata.put("modifiedAfterTransfer", modifiedAfterTransfer);
        try {
            return OBJECT_MAPPER.writeValueAsString(metadata);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize processed-file metadata", e);
        }
    }

    @Override
    public ValkeyResult<Void> markAsError(String sessionId, String relativePath, String errorMessage) {
        try {
            String errorKey = rootPrefix + "session:" + sessionId + ":errors";
            redisTemplate.opsForHash().put(errorKey, relativePath, errorMessage);
            log.error("Error recorded for {}: {}", relativePath, errorMessage);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error marking error in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.ERROR_RECORD_FAILED);
        }
    }

    @Override
    public ValkeyResult<Void> markAsSkipped(String sessionId, String relativePath, String reason) {
        try {
            String skippedKey = rootPrefix + "session:" + sessionId + ":skipped";
            String value = reason + "|" + System.currentTimeMillis();
            redisTemplate.opsForHash().put(skippedKey, relativePath, value);
            log.debug("Marked as skipped: {} (reason: {})", relativePath, reason);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error marking skipped in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.SKIP_RECORD_FAILED);
        }
    }

    @Override
    public ValkeyResult<Boolean> isDuplicate(String sessionId, String fileHash) {
        try {
            return ValkeyResult.success(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(rootPrefix + "session:" + sessionId + ":hashes", fileHash)));
        } catch (Exception e) {
            log.error("Error checking duplicate in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.DUPLICATE_CHECK_FAILED);
        }
    }

    @Override
    public ValkeyResult<Void> updateLastProcessedFile(String sessionId, String relativePath) {
        try {
            redisTemplate.opsForValue().set(rootPrefix + "session:" + sessionId + ":last_file", relativePath);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error updating last file in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.LAST_FILE_UPDATE_FAILED);
        }
    }

    @Override
    public ValkeyResult<Void> updateSessionStatus(String sessionId, String status) {
        try {
            redisTemplate.opsForHash().put(rootPrefix + "session:" + sessionId, "status", status);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error updating session status in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.STATUS_UPDATE_FAILED);
        }
    }

    @Override
    public ValkeyResult<Void> incrementStat(String sessionId, String statName) {
        try {
            String key = rootPrefix + "session:" + sessionId + ":stats";
            redisTemplate.opsForHash().increment(key, statName, 1);
            return ValkeyResult.success(null);
        } catch (Exception e) {
            log.error("Error incrementing stat in Valkey: {}", e.getMessage());
            return ValkeyResult.failure(ValkeyError.STAT_INCREMENT_FAILED);
        }
    }

    @PreDestroy
    public void cleanup() {
        log.info("Valkey state service shutdown - releasing resources gracefully.");
        // StringRedisTemplate connection pool is closed by Spring container lifecycle
    }

    @Override
    public ValkeyResult<Void> flushDb() {
        log.info("flushDb() called but is a no-op per HIDP anti-batch mandate (database not flushed).");
        return ValkeyResult.success(null);
    }

    @Override
    public String getConnectionInfo() {
        return host + ":" + port;
    }

    /** Get all session IDs currently stored in Valkey using a non-blocking cursor scan. */
    public Set<String> listSessionIds() {
        try {
            Set<String> keys = scanKeys(rootPrefix + "session:*");
            return extractSessionIds(keys, rootPrefix);
        } catch (Exception e) {
            log.error("Error listing session IDs: {}", e.getMessage());
            return Collections.emptySet();
        }
    }

    private Set<String> scanKeys(String pattern) {
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(SCAN_COUNT).build();
        Set<String> keys = new LinkedHashSet<>();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            if (cursor != null) {
                while (cursor.hasNext()) {
                    keys.add(cursor.next());
                }
            }
        }
        return keys;
    }

    /**
     * Extracts top-level session IDs from Redis keys, ignoring per-session
     * subkeys such as {@code session:<id>:processed}.
     */
    static Set<String> extractSessionIds(Set<String> keys, String prefix) {
        String sessionPrefix = prefix + "session:";
        return keys.stream()
                .filter(key -> key.startsWith(sessionPrefix))
                .map(key -> key.substring(sessionPrefix.length()))
                .filter(id -> !id.isEmpty() && !id.contains(":"))
                .collect(Collectors.toSet());
    }

    /** Get all processed file hashes for a given session. */
    public Set<String> getProcessedFileHashes(String sessionId) {
        try {
            String hashKey = rootPrefix + "session:" + sessionId + ":hashes";
            return redisTemplate.opsForSet().members(hashKey);
        } catch (Exception e) {
            log.error("Error getting processed hashes for session {}: {}", sessionId, e.getMessage());
            return Collections.emptySet();
        }
    }

    /** Get session metadata (status, start time) for a given session ID. */
    @SuppressWarnings("unchecked")
    public Map<String, String> getSessionMetadata(String sessionId) {
        try {
            String key = rootPrefix + "session:" + sessionId;
            Map<Object, Object> raw = redisTemplate.opsForHash().entries(key);
            return raw.entrySet().stream()
                    .collect(java.util.stream.Collectors.toMap(
                            e -> String.valueOf(e.getKey()),
                            e -> String.valueOf(e.getValue())));
        } catch (Exception e) {
            log.error("Error getting session metadata for {}: {}", sessionId, e.getMessage());
            return Collections.emptyMap();
        }
    }

    // Getter for namespace (used by tests)
    public String getRootPrefix() {
        return rootPrefix;
    }
}