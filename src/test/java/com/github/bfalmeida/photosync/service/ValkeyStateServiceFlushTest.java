package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ValkeyStateServiceFlushTest {

    private StringRedisTemplate redisTemplate;
    private ValkeyStateService service;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        service = new ValkeyStateService(redisTemplate);
    }

    @Test
    void flushDbScansOnlyApplicationSessionKeysAndDeletesThem() {
        Cursor<String> cursor = mockCursor("local-photo-sync:session:a",
                "local-photo-sync:session:a:processed",
                "local-photo-sync:session:b");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.delete(any(java.util.Collection.class))).thenReturn(3L);

        ValkeyResult<Void> result = service.flushDb();

        assertTrue(result.isSuccess());
        ArgumentCaptor<ScanOptions> optionsCaptor = ArgumentCaptor.forClass(ScanOptions.class);
        verify(redisTemplate).scan(optionsCaptor.capture());
        assertEquals("local-photo-sync:session:*", optionsCaptor.getValue().getPattern());
        ArgumentCaptor<java.util.Collection<String>> keysCaptor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(redisTemplate).delete(keysCaptor.capture());
        assertEquals(List.of(
                "local-photo-sync:session:a",
                "local-photo-sync:session:a:processed",
                "local-photo-sync:session:b"), List.copyOf(keysCaptor.getValue()));
        verify(cursor).close();
    }

    @Test
    void flushDbSucceedsWithoutDeleteWhenNoSessionKeysExist() {
        Cursor<String> cursor = mockCursor();
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        ValkeyResult<Void> result = service.flushDb();

        assertTrue(result.isSuccess());
        verify(redisTemplate, never()).delete(any(java.util.Collection.class));
        verify(cursor).close();
    }

    @Test
    void flushDbReturnsFlushFailedWhenScanThrows() {
        when(redisTemplate.scan(any(ScanOptions.class))).thenThrow(new RuntimeException("connection lost"));

        ValkeyResult<Void> result = service.flushDb();

        assertTrue(result.isFailure());
        assertEquals(ValkeyError.FLUSH_FAILED, result.getError());
    }

    @Test
    void flushDbReturnsSuccessWhenDeleteReturnsNull() {
        Cursor<String> cursor = mockCursor("local-photo-sync:session:a");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.delete(any(java.util.Collection.class))).thenReturn(null);

        ValkeyResult<Void> result = service.flushDb();

        assertTrue(result.isSuccess());
    }

    @SuppressWarnings("unchecked")
    private Cursor<String> mockCursor(String... keys) {
        Cursor<String> cursor = mock(Cursor.class);
        java.util.Iterator<String> iterator = List.of(keys).iterator();
        when(cursor.hasNext()).thenAnswer(invocation -> iterator.hasNext());
        when(cursor.next()).thenAnswer(invocation -> iterator.next());
        return cursor;
    }
}
