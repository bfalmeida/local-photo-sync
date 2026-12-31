package com.github.bfalmeida.photosync.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ValkeyStateServiceHardeningTest {

    private StringRedisTemplate redisTemplate;
    private ValkeyStateService service;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        service = new ValkeyStateService(redisTemplate);
    }

    @Test
    void markAsProcessedSerializesArbitraryPathsAndHashesAsValidJson() throws Exception {
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);

        String relativePath = "folder/\"quoted\"\\name\nnewline.jpg";
        String fileHash = "hash\"with\\slashes\nand-quotes";
        String destination = "/dest/path with \"quotes\" and \\backslash\\ and \nnewline";
        ValkeyResult<Void> result = service.markAsProcessedWithMetadata(
                "session-1", relativePath, fileHash, destination, 123L, 456L, true);

        assertTrue(result.isSuccess());
        ArgumentCaptor<Object> metadataCaptor = ArgumentCaptor.forClass(Object.class);
        verify(hashOps).put(eq("local-photo-sync:session:session-1:processed"), eq(relativePath), metadataCaptor.capture());

        JsonNode json = new ObjectMapper().readTree(String.valueOf(metadataCaptor.getValue()));
        assertEquals(fileHash, json.get("hash").asText());
        assertEquals(destination, json.get("destination").asText());
        assertEquals(123L, json.get("size").asLong());
        assertEquals(456L, json.get("createdAt").asLong());
        assertTrue(json.get("modifiedAfterTransfer").asBoolean());
        assertTrue(json.get("movedAt").asLong() > 0);
        verify(setOps).add("local-photo-sync:session:session-1:hashes", fileHash);
    }

    @Test
    void markAsProcessedOmitsNullOptionalFields() throws Exception {
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);

        assertTrue(service.markAsProcessed("session-1", "IMG.jpg", "hash").isSuccess());

        ArgumentCaptor<Object> metadataCaptor = ArgumentCaptor.forClass(Object.class);
        verify(hashOps).put(eq("local-photo-sync:session:session-1:processed"), eq("IMG.jpg"), metadataCaptor.capture());
        JsonNode json = new ObjectMapper().readTree(String.valueOf(metadataCaptor.getValue()));
        assertEquals("hash", json.get("hash").asText());
        assertFalse(json.has("destination"));
        assertFalse(json.has("size"));
        assertFalse(json.has("createdAt"));
        assertFalse(json.get("modifiedAfterTransfer").asBoolean());
    }

    @Test
    void listSessionIdsUsesScanAndExtractsOnlyTopLevelSessions() {
        Cursor<String> cursor = mockCursor(
                "custom:session:a",
                "custom:session:a:processed",
                "custom:session:b:hashes",
                "custom:session:b",
                "other:session:c");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        ReflectionTestUtils.setField(service, "rootPrefix", "custom:");
        Set<String> sessions = service.listSessionIds();

        assertEquals(Set.of("a", "b"), sessions);
        ArgumentCaptor<ScanOptions> optionsCaptor = ArgumentCaptor.forClass(ScanOptions.class);
        verify(redisTemplate).scan(optionsCaptor.capture());
        assertEquals("custom:session:*", optionsCaptor.getValue().getPattern());
        verify(redisTemplate, never()).keys(anyString());
        verify(cursor).close();
    }

    @Test
    void listSessionIdsReturnsEmptySetOnScanFailure() {
        when(redisTemplate.scan(any(ScanOptions.class))).thenThrow(new RuntimeException("connection lost"));

        assertTrue(service.listSessionIds().isEmpty());
    }

    @Test
    void listSessionIdsReturnsEmptySetWhenNoKeysScanned() {
        Cursor<String> cursor = mockCursor();
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        assertTrue(service.listSessionIds().isEmpty());
        verify(cursor).close();
    }

    @Test
    void connectionInfoAndNamespaceUseConfiguredProperties() {
        ReflectionTestUtils.setField(service, "rootPrefix", "configured-ns:");
        ReflectionTestUtils.setField(service, "host", "valkey.internal");
        ReflectionTestUtils.setField(service, "port", 6380);

        assertEquals("valkey.internal:6380", service.getConnectionInfo());
        assertEquals("configured-ns:", service.getRootPrefix());
    }

    @Test
    void connectionInfoHasSafeDefaultsWhenConstructedDirectly() {
        assertEquals("127.0.0.1:6379", service.getConnectionInfo());
        assertEquals("local-photo-sync:", service.getRootPrefix());
    }

    @Test
    void initializationLogsConfiguredNamespaceAndHostAfterBinding() {
        ReflectionTestUtils.setField(service, "rootPrefix", "configured-ns:");
        ReflectionTestUtils.setField(service, "host", "valkey.internal");
        ReflectionTestUtils.setField(service, "port", 6380);
        Logger logger = (Logger) LoggerFactory.getLogger(ValkeyStateService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service.logInitialization();
        } finally {
            logger.detachAppender(appender);
        }

        assertTrue(appender.list.stream().anyMatch(event -> {
            String message = event.getFormattedMessage();
            return message.contains("configured-ns:") && message.contains("valkey.internal")
                    && message.contains("6380");
        }));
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
