package com.github.bfalmeida.photosync.cli;

import com.github.bfalmeida.photosync.service.SyncStateRepository;
import com.github.bfalmeida.photosync.service.ValkeyError;
import com.github.bfalmeida.photosync.service.ValkeyResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DoctorReportServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void caseSensitivityDetectionMatchesFilesystem() throws IOException {
        Path probe = tempDir.resolve("CaseCheckFile.tmp");
        Files.createFile(probe);
        boolean filesystemIsCaseSensitive = !Files.exists(tempDir.resolve("casecheckfile.tmp"));

        assertEquals(filesystemIsCaseSensitive, DoctorReportService.isCaseSensitive(tempDir));
    }

    @Test
    void reportDescribesActualFilesystemCaseSensitivity() throws IOException {
        SyncStateRepository repository = mock(SyncStateRepository.class);
        when(repository.ping()).thenReturn(ValkeyResult.failure(ValkeyError.CONNECTION_FAILED));
        boolean caseSensitive = DoctorReportService.isCaseSensitive(Path.of(System.getProperty("java.io.tmpdir")));

        String report = new DoctorReportService(repository).generateReport(null, null);

        String expected = caseSensitive
                ? "Filesystem is case-sensitive"
                : "Filesystem is case-insensitive";
        String unexpected = caseSensitive
                ? "Filesystem is case-insensitive"
                : "Filesystem is case-sensitive";
        assertTrue(report.contains(expected), "Expected report to contain: " + expected);
        assertFalse(report.contains(unexpected), "Report should not contain: " + unexpected);
        assertTrue(report.contains("Health Check Complete"));
    }

    @Test
    void reportAcceptsDestinationOutsideSourceParent() throws IOException {
        Path source = tempDir.resolve("rootA/source");
        Path destination = tempDir.resolve("rootB/destination");
        Files.createDirectories(source);
        Files.createDirectories(destination);
        SyncStateRepository repository = mock(SyncStateRepository.class);
        when(repository.ping()).thenReturn(ValkeyResult.failure(ValkeyError.CONNECTION_FAILED));

        String report = new DoctorReportService(repository)
                .generateReport(source.toString(), destination.toString());

        assertTrue(report.contains("Destination directory: " + destination));
        assertFalse(report.contains("Destination directory: " + destination + "\n   \u21b3 Error:"));
        assertTrue(report.contains("Writable:"));
    }
}
