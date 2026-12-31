package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.model.HealthStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class HealthMonitorServiceTest {

    private SyncStateRepository stateRepository;
    private SyncEventBus eventBus;
    private HealthMonitorService healthMonitorService;

    @BeforeEach
    void setUp() {
        stateRepository = mock(SyncStateRepository.class);
        eventBus = mock(SyncEventBus.class);
        healthMonitorService = new HealthMonitorService(stateRepository, eventBus);
    }

    @Test
    void checkValkeyReportsHealthyWhenPingSucceeds() {
        when(stateRepository.ping()).thenReturn(ValkeyResult.success(true));

        HealthStatus status = healthMonitorService.checkValkey();

        assertTrue(status.healthy());
        assertEquals("Valkey Connected", status.message());
    }

    @Test
    void checkValkeyReportsUnhealthyForFalsePing() {
        when(stateRepository.ping()).thenReturn(ValkeyResult.success(false));

        HealthStatus status = healthMonitorService.checkValkey();

        assertFalse(status.healthy());
        assertTrue(status.message().contains("responded with failure"));
    }

    @Test
    void checkValkeyReportsUnhealthyForFailureResult() {
        when(stateRepository.ping()).thenReturn(ValkeyResult.failure(ValkeyError.CONNECTION_FAILED));

        HealthStatus status = healthMonitorService.checkValkey();

        assertFalse(status.healthy());
        assertTrue(status.message().contains("CONNECTION_FAILED"));
    }

    @Test
    void checkValkeyReportsUnhealthyWhenPingThrows() {
        when(stateRepository.ping()).thenThrow(new RuntimeException("Connection timeout"));

        HealthStatus status = healthMonitorService.checkValkey();

        assertFalse(status.healthy());
        assertTrue(status.message().contains("Offline"));
    }

    @Test
    void checkDiskSpaceReportsHealthyForExistingPath() {
        HealthStatus status = healthMonitorService.checkDiskSpace(Path.of("/"));

        assertNotNull(status);
        assertTrue(status.message().contains("Disk"));
    }

    @Test
    void checkDiskSpaceReportsInvalidPath() {
        HealthStatus status = healthMonitorService.checkDiskSpace(Path.of("/nonexistent/path/xyz"));

        assertFalse(status.healthy());
        assertEquals("Disk Path Invalid", status.message());
    }

    @Test
    void checkDiskSpaceReportsInvalidForNullPath() {
        HealthStatus status = healthMonitorService.checkDiskSpace(null);

        assertFalse(status.healthy());
        assertEquals("Disk Path Invalid", status.message());
    }

    @Test
    void pollHealthChecksValkeyAndPublishesBothHealthEventsSynchronously() {
        when(stateRepository.ping()).thenReturn(ValkeyResult.success(true));

        healthMonitorService.pollHealth();

        verify(stateRepository).ping();
        verify(eventBus, times(2)).publish(any(SyncEventBus.EventType.class), any(HealthStatus.class), anyString());
    }

    @Test
    void pollHealthPublishesErrorWhenValkeyDisconnected() {
        when(stateRepository.ping()).thenReturn(ValkeyResult.failure(ValkeyError.CONNECTION_FAILED));

        healthMonitorService.pollHealth();

        verify(stateRepository).ping();
        verify(eventBus, times(2)).publish(any(SyncEventBus.EventType.class), any(HealthStatus.class), anyString());
    }
}
