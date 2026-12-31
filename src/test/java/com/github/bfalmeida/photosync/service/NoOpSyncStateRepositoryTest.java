package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NoOpSyncStateRepositoryTest {

    private final NoOpSyncStateRepository repository = new NoOpSyncStateRepository();

    @Test
    void sessionAndFileOperationsSucceedWithoutPersistingState() {
        assertTrue(repository.createSession("s1", "/src", "/dst").isSuccess());
        assertTrue(repository.createSession("s1", "/src", "/dst", true).isSuccess());
        assertTrue(repository.isProcessed("s1", "a.jpg").isSuccess());
        assertFalse(repository.isProcessed("s1", "a.jpg").getValue());
        assertTrue(repository.markAsProcessed("s1", "a.jpg", "hash").isSuccess());
        assertTrue(repository.markAsProcessedWithMetadata(
                "s1", "a.jpg", "hash", "/dst/a.jpg", 10L, 20L, true).isSuccess());
        assertTrue(repository.markAsError("s1", "a.jpg", "error").isSuccess());
        assertTrue(repository.markAsSkipped("s1", "a.jpg", "reason").isSuccess());
        assertTrue(repository.updateLastProcessedFile("s1", "a.jpg").isSuccess());
        assertTrue(repository.updateSessionStatus("s1", "COMPLETED").isSuccess());
        assertTrue(repository.incrementStat("s1", "copied").isSuccess());
    }

    @Test
    void duplicateCheckReportsNotDuplicateAndFlushSucceeds() {
        ValkeyResult<Boolean> duplicate = repository.isDuplicate("s1", "hash");

        assertTrue(duplicate.isSuccess());
        assertFalse(duplicate.getValue());
        assertTrue(repository.flushDb().isSuccess());
    }

    @Test
    void pingReportsConnectionFailureAndConnectionInfoIsDisabled() {
        ValkeyResult<Boolean> ping = repository.ping();

        assertTrue(ping.isFailure());
        assertEquals(ValkeyError.CONNECTION_FAILED, ping.getError());
        assertEquals("disabled", repository.getConnectionInfo());
    }
}
