package com.github.bfalmeida.photosync.cli;

import com.github.bfalmeida.photosync.service.SyncStateRepository;
import com.github.bfalmeida.photosync.service.ValkeyError;
import com.github.bfalmeida.photosync.service.ValkeyResult;
import com.github.bfalmeida.photosync.service.ValkeyStateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Map;
import java.util.Set;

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
    void reportSkipsValkeyWhenRepositoryNotConfigured() {
        String report = new DoctorReportService(null).generateReport(null, null);

        assertTrue(report.contains("Not configured (running in stateless mode)"));
        assertTrue(report.contains("3. VALKEY STATE HEALTH"));
        assertTrue(report.contains("Skipped - no state repository configured"));
    }

    @Test
    void reportShowsConnectedStatusWithoutDetailedSessionsForGenericRepository() {
        SyncStateRepository repository = mock(SyncStateRepository.class);
        when(repository.ping()).thenReturn(ValkeyResult.success(true));
        when(repository.getConnectionInfo()).thenReturn("localhost:6379");

        String report = new DoctorReportService(repository).generateReport(null, null);

        assertTrue(report.contains("STATUS: Connected"));
        assertTrue(report.contains("Host: localhost:6379"));
        assertTrue(report.contains("Skipped - source/destination not validated"));
    }

    @Test
    void reportShowsDisconnectedForPingFailureAndFalseResult() {
        SyncStateRepository failing = mock(SyncStateRepository.class);
        when(failing.ping()).thenReturn(ValkeyResult.failure(ValkeyError.CONNECTION_FAILED));
        when(failing.getConnectionInfo()).thenReturn("localhost:6379");

        String failureReport = new DoctorReportService(failing).generateReport(null, null);

        assertTrue(failureReport.contains("STATUS: Disconnected"));
        assertTrue(failureReport.contains("CONNECTION_FAILED"));

        SyncStateRepository falseResult = mock(SyncStateRepository.class);
        when(falseResult.ping()).thenReturn(ValkeyResult.success(false));
        when(falseResult.getConnectionInfo()).thenReturn("localhost:6379");

        String falseReport = new DoctorReportService(falseResult).generateReport(null, null);

        assertTrue(falseReport.contains("Valkey ping returned false"));
    }

    @Test
    void reportHandlesPingException() {
        SyncStateRepository repository = mock(SyncStateRepository.class);
        when(repository.ping()).thenThrow(new RuntimeException("timeout"));

        String report = new DoctorReportService(repository).generateReport(null, null);

        assertTrue(report.contains("STATUS: Connection failed"));
        assertTrue(report.contains("Error: timeout"));
    }

    @Test
    void reportValidatesReadableSourceAndWritableDestination() throws IOException {
        Path source = tempDir.resolve("source");
        Path destination = tempDir.resolve("destination");
        Files.createDirectories(source);
        Files.createDirectories(destination);

        String report = new DoctorReportService(null).generateReport(source.toString(), destination.toString());

        assertTrue(report.contains("Source directory: " + source));
        assertTrue(report.contains("Readable: Yes"));
        assertTrue(report.contains("Destination directory: " + destination));
        assertTrue(report.contains("Writable: Yes"));
    }

    @Test
    void reportReportsInvalidSourcePathWithoutCrashing() {
        String report = new DoctorReportService(null).generateReport("bad\u0000path", null);

        assertTrue(report.contains("Source directory: bad"));
        assertTrue(report.contains("Error: Invalid path"));
        assertTrue(report.contains("3. VALKEY STATE HEALTH"));
    }

    @Test
    void reportReportsMissingAndNonDirectorySource() throws IOException {
        Path missing = tempDir.resolve("missing");
        String missingReport = new DoctorReportService(null).generateReport(missing.toString(), null);
        assertTrue(missingReport.contains("Error: Directory does not exist"));

        Path file = tempDir.resolve("file.jpg");
        Files.writeString(file, "content");
        String fileReport = new DoctorReportService(null).generateReport(file.toString(), null);
        assertTrue(fileReport.contains("Error: Path is not a directory"));
    }

    @Test
    void reportReportsUnreadableSource() throws IOException {
        Path source = tempDir.resolve("unreadable-source");
        Files.createDirectories(source);
        Set<PosixFilePermission> original = Files.getPosixFilePermissions(source);
        Files.setPosixFilePermissions(source, Set.of(PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isReadable(source),
                    "Cannot simulate unreadable directory in this environment");
            String report = new DoctorReportService(null).generateReport(source.toString(), null);
            assertTrue(report.contains("Readable: No"));
            assertTrue(report.contains("Error: Source directory is not readable"));
        } finally {
            Files.setPosixFilePermissions(source, original);
        }
    }

    @Test
    void reportReportsInvalidDestinationPathWithoutCrashing() {
        String report = new DoctorReportService(null).generateReport(null, "bad\u0000path");

        assertTrue(report.contains("Destination directory: bad"));
        assertTrue(report.contains("Error: Invalid path"));
    }

    @Test
    void reportReportsDestinationThatIsAFile() throws IOException {
        Path file = tempDir.resolve("destination-file.txt");
        Files.writeString(file, "content");

        String report = new DoctorReportService(null).generateReport(null, file.toString());

        assertTrue(report.contains("Path exists but is not a directory"));
    }

    @Test
    void reportReportsMissingDestinationWithWritableParent() {
        Path destination = tempDir.resolve("new/nested/destination");

        String report = new DoctorReportService(null).generateReport(null, destination.toString());

        assertTrue(report.contains("Exists: No (will be created if needed)"));
        assertTrue(report.contains("Writable: Yes"));
    }

    @Test
    void reportReportsUnwritableDestination() throws IOException {
        Path destination = tempDir.resolve("readonly-dest");
        Files.createDirectories(destination);
        Set<PosixFilePermission> original = Files.getPosixFilePermissions(destination);
        Files.setPosixFilePermissions(destination, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isWritable(destination),
                    "Cannot simulate unwritable directory in this environment");
            String report = new DoctorReportService(null).generateReport(null, destination.toString());
            assertTrue(report.contains("Writable: No"));
            assertTrue(report.contains("Error: Destination directory is not writable"));
        } finally {
            Files.setPosixFilePermissions(destination, original);
        }
    }

    @Test
    void reportReportsMissingDestinationWithUnwritableParent() throws IOException {
        Path parent = tempDir.resolve("readonly-parent");
        Files.createDirectories(parent);
        Path destination = parent.resolve("child/destination");
        Set<PosixFilePermission> original = Files.getPosixFilePermissions(parent);
        Files.setPosixFilePermissions(parent, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isWritable(parent),
                    "Cannot simulate unwritable parent in this environment");
            String report = new DoctorReportService(null).generateReport(null, destination.toString());
            assertTrue(report.contains("Parent directory is not writable"));
        } finally {
            Files.setPosixFilePermissions(parent, original);
        }
    }

    @Test
    void reportListsStaleSessionsAndIgnoresMalformedStartTimes() throws IOException {
        Path source = tempDir.resolve("source-sessions");
        Path destination = tempDir.resolve("dest-sessions");
        Files.createDirectories(source);
        Files.createDirectories(destination);
        ValkeyStateService repository = mock(ValkeyStateService.class);
        when(repository.ping()).thenReturn(ValkeyResult.success(true));
        when(repository.listSessionIds()).thenReturn(Set.of("abcdefgh12345678", "malformed-session"));
        long staleStart = System.currentTimeMillis() - (25L * 60 * 60 * 1000);
        when(repository.getSessionMetadata("abcdefgh12345678"))
                .thenReturn(Map.of("status", "STARTED", "startTime", String.valueOf(staleStart)));
        when(repository.getSessionMetadata("malformed-session"))
                .thenReturn(Map.of("status", "STARTED", "startTime", "not-a-number"));

        String report = new DoctorReportService(repository)
                .generateReport(source.toString(), destination.toString());

        assertTrue(report.contains("Session count: 2"));
        assertTrue(report.contains("abcdefgh... appears stale"));
        assertTrue(report.contains("malformed-session"));
        assertTrue(report.contains("Detailed file orphan/unindexed checks"));
    }

    @Test
    void reportHandlesEmptySessionsAndNullMetadata() throws IOException {
        Path source = tempDir.resolve("source-empty-sessions");
        Path destination = tempDir.resolve("dest-empty-sessions");
        Files.createDirectories(source);
        Files.createDirectories(destination);
        ValkeyStateService repository = mock(ValkeyStateService.class);
        when(repository.ping()).thenReturn(ValkeyResult.success(true));
        when(repository.listSessionIds()).thenReturn(Set.of());

        String emptyReport = new DoctorReportService(repository)
                .generateReport(source.toString(), destination.toString());
        assertTrue(emptyReport.contains("No active sessions found"));

        ValkeyStateService nullMetadataRepository = mock(ValkeyStateService.class);
        when(nullMetadataRepository.ping()).thenReturn(ValkeyResult.success(true));
        when(nullMetadataRepository.listSessionIds()).thenReturn(Set.of("session-1"));
        when(nullMetadataRepository.getSessionMetadata("session-1")).thenReturn(null);

        String nullMetadataReport = new DoctorReportService(nullMetadataRepository)
                .generateReport(source.toString(), destination.toString());
        assertTrue(nullMetadataReport.contains("session-1"));
    }

    @Test
    void reportHandlesDisconnectedAndThrowingValkeyStateHealth() throws IOException {
        Path source = tempDir.resolve("source-state");
        Path destination = tempDir.resolve("dest-state");
        Files.createDirectories(source);
        Files.createDirectories(destination);
        SyncStateRepository disconnected = mock(SyncStateRepository.class);
        when(disconnected.ping()).thenReturn(ValkeyResult.success(false));

        String disconnectedReport = new DoctorReportService(disconnected)
                .generateReport(source.toString(), destination.toString());
        assertTrue(disconnectedReport.contains("Skipped - Valkey not connected"));

        SyncStateRepository throwing = mock(SyncStateRepository.class);
        when(throwing.ping())
                .thenReturn(ValkeyResult.success(true))
                .thenThrow(new RuntimeException("midcheck failure"));

        String throwingReport = new DoctorReportService(throwing)
                .generateReport(source.toString(), destination.toString());
        assertTrue(throwingReport.contains("Error checking Valkey state: midcheck failure"));
    }
}
