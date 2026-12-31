package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ValkeyStateServiceMockTest {

    private StringRedisTemplate redisTemplate;
    private HashOperations<String, Object, Object> hashOps;
    private SetOperations<String, String> setOps;
    private ValueOperations<String, String> valueOps;
    private ValkeyStateService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        hashOps = mock(HashOperations.class);
        setOps = mock(SetOperations.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        service = new ValkeyStateService(redisTemplate);
        ReflectionTestUtils.setField(service, "rootPrefix", "test:");
    }

    @Test
    void constructorRejectsNullTemplate() {
        assertThrows(IllegalArgumentException.class, () -> new ValkeyStateService(null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void pingReturnsTrueWhenConnectionRepliesPong() {
        when(redisTemplate.execute(any(RedisCallback.class))).thenAnswer(invocation -> {
            RedisCallback<String> callback = invocation.getArgument(0);
            RedisConnection connection = mock(RedisConnection.class);
            when(connection.ping()).thenReturn("PONG");
            return callback.doInRedis(connection);
        });

        ValkeyResult<Boolean> result = service.ping();

        assertTrue(result.isSuccess());
        assertTrue(result.getValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pingReturnsFalseForUnexpectedReply() {
        when(redisTemplate.execute(any(RedisCallback.class))).thenAnswer(invocation -> {
            RedisCallback<String> callback = invocation.getArgument(0);
            RedisConnection connection = mock(RedisConnection.class);
            when(connection.ping()).thenReturn("PING");
            return callback.doInRedis(connection);
        });

        ValkeyResult<Boolean> result = service.ping();

        assertTrue(result.isSuccess());
        assertFalse(result.getValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pingMapsExceptionToConnectionFailed() {
        when(redisTemplate.execute(any(RedisCallback.class))).thenThrow(new RuntimeException("down"));

        ValkeyResult<Boolean> result = service.ping();

        assertFailure(result, ValkeyError.CONNECTION_FAILED);
    }

    @Test
    void createSessionWritesSessionFieldsWhenMissing() {
        when(redisTemplate.hasKey("test:session:s1")).thenReturn(false);

        ValkeyResult<Void> result = service.createSession("s1", "/src", "/dst");

        assertTrue(result.isSuccess());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> fieldsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(hashOps).putAll(eq("test:session:s1"), fieldsCaptor.capture());
        Map<String, String> fields = fieldsCaptor.getValue();
        assertEquals("/src", fields.get("source"));
        assertEquals("/dst", fields.get("destination"));
        assertEquals("STARTED", fields.get("status"));
        assertNotNull(fields.get("startTime"));
    }

    @Test
    void createSessionWithAppendResumesExistingSession() {
        when(redisTemplate.hasKey("test:session:s1")).thenReturn(true);

        ValkeyResult<Void> result = service.createSession("s1", "/src", "/dst", true);

        assertTrue(result.isSuccess());
        verify(hashOps).put("test:session:s1", "status", "RESUMED");
        verify(hashOps).put(eq("test:session:s1"), eq("resumeTime"), anyString());
        verify(hashOps, never()).putAll(anyString(), anyMap());
    }

    @Test
    void createSessionWithAppendCreatesWhenSessionDoesNotExist() {
        when(redisTemplate.hasKey("test:session:new")).thenReturn(false);

        ValkeyResult<Void> result = service.createSession("new", "/src", "/dst", true);

        assertTrue(result.isSuccess());
        verify(hashOps).putAll(eq("test:session:new"), anyMap());
    }

    @Test
    void createSessionMapsFailureToSessionCreateFailed() {
        when(redisTemplate.hasKey(anyString())).thenThrow(new RuntimeException("boom"));

        ValkeyResult<Void> result = service.createSession("s1", "/src", "/dst");

        assertFailure(result, ValkeyError.SESSION_CREATE_FAILED);
    }

    @Test
    void isProcessedReturnsTrueAndFalseFromHashKey() {
        when(hashOps.hasKey("test:session:s1:processed", "a.jpg")).thenReturn(true);
        when(hashOps.hasKey("test:session:s1:processed", "b.jpg")).thenReturn(false);

        ValkeyResult<Boolean> processed = service.isProcessed("s1", "a.jpg");
        ValkeyResult<Boolean> missing = service.isProcessed("s1", "b.jpg");

        assertTrue(processed.isSuccess());
        assertTrue(processed.getValue());
        assertTrue(missing.isSuccess());
        assertFalse(missing.getValue());
    }

    @Test
    void isProcessedMapsFailureToProcessedCheckFailed() {
        when(hashOps.hasKey(anyString(), any())).thenThrow(new RuntimeException("boom"));

        assertFailure(service.isProcessed("s1", "a.jpg"), ValkeyError.PROCESSED_CHECK_FAILED);
    }

    @Test
    void markAsProcessedStoresMetadataAndHash() {
        when(hashOps.hasKey(anyString(), any())).thenReturn(false);

        ValkeyResult<Void> result = service.markAsProcessedWithMetadata(
                "s1", "photos/a.jpg", "hash-1", "/dest/a.jpg", 42L, 1234L, true);

        assertTrue(result.isSuccess());
        ArgumentCaptor<Object> metadataCaptor = ArgumentCaptor.forClass(Object.class);
        verify(hashOps).put(eq("test:session:s1:processed"), eq("photos/a.jpg"), metadataCaptor.capture());
        String json = String.valueOf(metadataCaptor.getValue());
        assertTrue(json.contains("\"hash\":\"hash-1\""));
        assertTrue(json.contains("\"destination\":\"/dest/a.jpg\""));
        assertTrue(json.contains("\"size\":42"));
        assertTrue(json.contains("\"createdAt\":1234"));
        assertTrue(json.contains("\"modifiedAfterTransfer\":true"));
        verify(setOps).add("test:session:s1:hashes", "hash-1");
    }

    @Test
    void markAsProcessedWithoutOptionalMetadataSucceeds() {
        ValkeyResult<Void> result = service.markAsProcessed("s1", "a.jpg", "hash-1");

        assertTrue(result.isSuccess());
        verify(hashOps).put(eq("test:session:s1:processed"), eq("a.jpg"), anyString());
        verify(setOps).add("test:session:s1:hashes", "hash-1");
    }

    @Test
    void markAsProcessedMapsFailureToProcessedMarkFailed() {
        doThrow(new RuntimeException("boom")).when(hashOps).put(anyString(), any(), any());

        assertFailure(service.markAsProcessed("s1", "a.jpg", "hash-1"), ValkeyError.PROCESSED_MARK_FAILED);
    }

    @Test
    void markAsErrorStoresErrorMessage() {
        ValkeyResult<Void> result = service.markAsError("s1", "a.jpg", "disk full");

        assertTrue(result.isSuccess());
        verify(hashOps).put("test:session:s1:errors", "a.jpg", "disk full");
    }

    @Test
    void markAsErrorMapsFailureToErrorRecordFailed() {
        doThrow(new RuntimeException("boom")).when(hashOps).put(anyString(), any(), any());

        assertFailure(service.markAsError("s1", "a.jpg", "disk full"), ValkeyError.ERROR_RECORD_FAILED);
    }

    @Test
    void markAsSkippedStoresReasonAndTimestamp() {
        ValkeyResult<Void> result = service.markAsSkipped("s1", "a.jpg", "undated");

        assertTrue(result.isSuccess());
        ArgumentCaptor<Object> valueCaptor = ArgumentCaptor.forClass(Object.class);
        verify(hashOps).put(eq("test:session:s1:skipped"), eq("a.jpg"), valueCaptor.capture());
        assertTrue(String.valueOf(valueCaptor.getValue()).startsWith("undated|"));
    }

    @Test
    void markAsSkippedMapsFailureToSkipRecordFailed() {
        doThrow(new RuntimeException("boom")).when(hashOps).put(anyString(), any(), any());

        assertFailure(service.markAsSkipped("s1", "a.jpg", "undated"), ValkeyError.SKIP_RECORD_FAILED);
    }

    @Test
    void isDuplicateChecksSessionHashSet() {
        when(setOps.isMember("test:session:s1:hashes", "hash-1")).thenReturn(true);
        when(setOps.isMember("test:session:s1:hashes", "hash-2")).thenReturn(false);

        ValkeyResult<Boolean> duplicate = service.isDuplicate("s1", "hash-1");
        ValkeyResult<Boolean> unique = service.isDuplicate("s1", "hash-2");

        assertTrue(duplicate.isSuccess());
        assertTrue(duplicate.getValue());
        assertTrue(unique.isSuccess());
        assertFalse(unique.getValue());
    }

    @Test
    void isDuplicateMapsFailureToDuplicateCheckFailed() {
        when(setOps.isMember(anyString(), (Object) any())).thenThrow(new RuntimeException("boom"));

        assertFailure(service.isDuplicate("s1", "hash-1"), ValkeyError.DUPLICATE_CHECK_FAILED);
    }

    @Test
    void updateLastProcessedFileStoresValue() {
        ValkeyResult<Void> result = service.updateLastProcessedFile("s1", "a.jpg");

        assertTrue(result.isSuccess());
        verify(valueOps).set("test:session:s1:last_file", "a.jpg");
    }

    @Test
    void updateLastProcessedFileMapsFailureToLastFileUpdateFailed() {
        doThrow(new RuntimeException("boom")).when(valueOps).set(anyString(), anyString());

        assertFailure(service.updateLastProcessedFile("s1", "a.jpg"), ValkeyError.LAST_FILE_UPDATE_FAILED);
    }

    @Test
    void updateSessionStatusWritesStatusField() {
        ValkeyResult<Void> result = service.updateSessionStatus("s1", "COMPLETED");

        assertTrue(result.isSuccess());
        verify(hashOps).put("test:session:s1", "status", "COMPLETED");
    }

    @Test
    void updateSessionStatusMapsFailureToStatusUpdateFailed() {
        doThrow(new RuntimeException("boom")).when(hashOps).put(anyString(), any(), any());

        assertFailure(service.updateSessionStatus("s1", "COMPLETED"), ValkeyError.STATUS_UPDATE_FAILED);
    }

    @Test
    void incrementStatIncrementsHashField() {
        ValkeyResult<Void> result = service.incrementStat("s1", "copied");

        assertTrue(result.isSuccess());
        verify(hashOps).increment("test:session:s1:stats", "copied", 1L);
    }

    @Test
    void incrementStatMapsFailureToStatIncrementFailed() {
        when(hashOps.increment(anyString(), any(), anyLong())).thenThrow(new RuntimeException("boom"));

        assertFailure(service.incrementStat("s1", "copied"), ValkeyError.STAT_INCREMENT_FAILED);
    }

    @Test
    void listSessionIdsExtractsTopLevelSessions() {
        Set<String> keys = Set.of("test:session:a", "test:session:a:processed", "test:session:b");
        when(redisTemplate.keys("test:session:*")).thenReturn(keys);
        Cursor<String> cursor = mockCursor(keys.toArray(String[]::new));
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        assertEquals(Set.of("a", "b"), service.listSessionIds());
    }

    @Test
    void listSessionIdsHandlesNullKeysAndErrors() {
        when(redisTemplate.keys("test:session:*")).thenReturn(null);
        assertTrue(service.listSessionIds().isEmpty());

        when(redisTemplate.keys("test:session:*")).thenThrow(new RuntimeException("boom"));
        when(redisTemplate.scan(any(ScanOptions.class))).thenThrow(new RuntimeException("boom"));
        assertTrue(service.listSessionIds().isEmpty());
    }

    @Test
    void getProcessedFileHashesReturnsMembersAndHandlesFailure() {
        when(setOps.members("test:session:s1:hashes")).thenReturn(Set.of("h1", "h2"));
        assertEquals(Set.of("h1", "h2"), service.getProcessedFileHashes("s1"));

        when(setOps.members("test:session:s1:hashes")).thenThrow(new RuntimeException("boom"));
        assertTrue(service.getProcessedFileHashes("s1").isEmpty());
    }

    @Test
    void getSessionMetadataConvertsEntriesAndHandlesFailure() {
        Map<Object, Object> entries = new LinkedHashMap<>();
        entries.put("status", "STARTED");
        entries.put("startTime", 123L);
        when(hashOps.entries("test:session:s1")).thenReturn(entries);

        Map<String, String> metadata = service.getSessionMetadata("s1");
        assertEquals("STARTED", metadata.get("status"));
        assertEquals("123", metadata.get("startTime"));

        when(hashOps.entries("test:session:s1")).thenThrow(new RuntimeException("boom"));
        assertTrue(service.getSessionMetadata("s1").isEmpty());
    }

    @Test
    void flushDbSucceedsForStatelessCallers() {
        Cursor<String> cursor = mockCursor();
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.delete(anyCollection())).thenReturn(0L);

        assertTrue(service.flushDb().isSuccess());
    }

    @Test
    void gettersReflectConfiguredPropertiesAndCleanupIsSafe() {
        ReflectionTestUtils.setField(service, "host", "example.test");
        ReflectionTestUtils.setField(service, "port", 6380);

        assertEquals("test:", service.getRootPrefix());
        assertEquals("example.test:6380", service.getConnectionInfo());
        assertDoesNotThrow(service::cleanup);
    }

    @Test
    void extractSessionIdsIgnoresSubkeysAndForeignPrefixes() {
        Set<String> keys = Set.of(
                "test:session:a",
                "test:session:a:processed",
                "test:session:",
                "other:session:b");
        assertEquals(Set.of("a"), ValkeyStateService.extractSessionIds(keys, "test:"));
        assertEquals(Collections.emptySet(), ValkeyStateService.extractSessionIds(Set.of(), "test:"));
    }

    private void assertFailure(ValkeyResult<?> result, ValkeyError error) {
        assertTrue(result.isFailure());
        assertEquals(error, result.getError());
    }

    @SuppressWarnings("unchecked")
    private Cursor<String> mockCursor(String... keys) {
        Cursor<String> cursor = mock(Cursor.class);
        java.util.Iterator<String> iterator = java.util.Arrays.asList(keys).iterator();
        when(cursor.hasNext()).thenAnswer(invocation -> iterator.hasNext());
        when(cursor.next()).thenAnswer(invocation -> iterator.next());
        return cursor;
    }
}
