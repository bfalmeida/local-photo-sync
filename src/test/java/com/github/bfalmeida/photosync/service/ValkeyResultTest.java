package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ValkeyResultTest {

    @Test
    void successExposesValueAndFallbackBehavior() {
        ValkeyResult<String> result = ValkeyResult.success("value");

        assertTrue(result.isSuccess());
        assertFalse(result.isFailure());
        assertEquals("value", result.getValue());
        assertEquals("value", result.getValueOrElse("default"));
        assertTrue(result.toString().contains("Success"));
    }

    @Test
    void successAllowsNullValue() {
        ValkeyResult<Void> result = ValkeyResult.success(null);

        assertTrue(result.isSuccess());
        assertFalse(result.isFailure());
        assertNull(result.getValue());
        assertNull(result.getValueOrElse(null));
    }

    @Test
    void failureExposesErrorAndFallbackValue() {
        ValkeyResult<String> result = ValkeyResult.failure(ValkeyError.CONNECTION_FAILED);

        assertFalse(result.isSuccess());
        assertTrue(result.isFailure());
        assertNull(result.getValue());
        assertEquals("default", result.getValueOrElse("default"));
        assertEquals(ValkeyError.CONNECTION_FAILED, result.getError());
        assertTrue(result.toString().contains("Failure"));
        assertTrue(result.toString().contains("CONNECTION_FAILED"));
    }

    @Test
    void allErrorCodesExposeCodeAndMessage() {
        assertEquals("CONNECTION_FAILED", ValkeyError.CONNECTION_FAILED.getCode());
        assertEquals("SESSION_CREATE_FAILED", ValkeyError.SESSION_CREATE_FAILED.getCode());
        assertEquals("PROCESSED_CHECK_FAILED", ValkeyError.PROCESSED_CHECK_FAILED.getCode());
        assertEquals("PROCESSED_MARK_FAILED", ValkeyError.PROCESSED_MARK_FAILED.getCode());
        assertEquals("ERROR_RECORD_FAILED", ValkeyError.ERROR_RECORD_FAILED.getCode());
        assertEquals("SKIP_RECORD_FAILED", ValkeyError.SKIP_RECORD_FAILED.getCode());
        assertEquals("DUPLICATE_CHECK_FAILED", ValkeyError.DUPLICATE_CHECK_FAILED.getCode());
        assertEquals("LAST_FILE_UPDATE_FAILED", ValkeyError.LAST_FILE_UPDATE_FAILED.getCode());
        assertEquals("STATUS_UPDATE_FAILED", ValkeyError.STATUS_UPDATE_FAILED.getCode());
        assertEquals("STAT_INCREMENT_FAILED", ValkeyError.STAT_INCREMENT_FAILED.getCode());
        assertEquals("FLUSH_FAILED", ValkeyError.FLUSH_FAILED.getCode());
        assertEquals("UNKNOWN", ValkeyError.UNKNOWN.getCode());
        for (ValkeyError error : ValkeyError.values()) {
            assertNotNull(error.getMessage());
            assertFalse(error.getMessage().isBlank());
        }
    }
}
