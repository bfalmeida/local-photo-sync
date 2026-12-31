package com.github.bfalmeida.photosync.cli;

import com.github.bfalmeida.photosync.service.PathSanitizer;
import com.github.bfalmeida.photosync.service.SyncStateRepository;
import com.github.bfalmeida.photosync.service.ValkeyResult;
import com.github.bfalmeida.photosync.service.ValkeyStateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Set;

/**
 * Builds the environment health report used by the doctor command.
 */
public class DoctorReportService {

    private static final Logger LOG = LoggerFactory.getLogger(DoctorReportService.class);
    private static final long STALE_SESSION_THRESHOLD_MS = 24 * 60 * 60 * 1000L;

    private final SyncStateRepository stateRepository;

    public DoctorReportService(SyncStateRepository stateRepository) {
        this.stateRepository = stateRepository;
    }

    public String generateReport(String source, String destination) {
        StringBuilder output = new StringBuilder();
        output.append("=== Sync Environment Health Check ===\n\n");

        appendValkeyConnectionStatus(output);

        Path validatedSource = null;
        Path validatedDestination = null;
        output.append("2. PATH PERMISSIONS CHECK\n");
        validatedSource = appendSourceCheck(output, source);
        validatedDestination = appendDestinationCheck(output, destination, validatedSource);

        appendValkeyStateHealth(output, validatedSource, validatedDestination);
        appendCaseSensitivityCheck(output);

        output.append("=== Health Check Complete ===\n");
        return output.toString();
    }

    private void appendValkeyConnectionStatus(StringBuilder output) {
        output.append("1. VALKEY CONNECTION STATUS\n");
        if (stateRepository == null) {
            output.append("   ⚪ STATUS: Not configured (running in stateless mode)\n");
            output.append("   \u21b3 VALKEY: Skipped - no state repository available\n\n");
            return;
        }
        try {
            long startTime = System.currentTimeMillis();
            ValkeyResult<Boolean> pingResult = stateRepository.ping();
            long latency = System.currentTimeMillis() - startTime;

            if (pingResult.isSuccess() && Boolean.TRUE.equals(pingResult.getValue())) {
                output.append("   🟢 STATUS: Connected (latency: ").append(latency).append("ms)\n");
                output.append("   \u21b3 Host: ").append(stateRepository.getConnectionInfo()).append("\n\n");
            } else {
                String errorMsg = pingResult.isFailure()
                        ? pingResult.getError().getCode() + ": " + pingResult.getError().getMessage()
                        : "Unknown error";
                output.append("   🔴 STATUS: Disconnected\n");
                output.append("   \u21b3 Error: ").append(errorMsg).append("\n");
                output.append("   \u21b3 Host: ").append(stateRepository.getConnectionInfo()).append("\n");
                output.append("   ⚠️  WARNING: Running in stateless mode - state persistence unavailable\n\n");
            }
        } catch (Exception e) {
            output.append("   🔴 STATUS: Connection failed\n");
            output.append("   \u21b3 Error: ").append(e.getMessage()).append("\n\n");
        }
    }

    private Path appendSourceCheck(StringBuilder output, String source) {
        if (source == null || source.isBlank()) {
            output.append("   ⚪ Source directory: Not specified\n\n");
            return null;
        }
        try {
            Path validatedSource = PathSanitizer.validateDirectory(source);
            output.append("   🟢 Source directory: ").append(source).append("\n");
            output.append("   \u21b3 Exists: Yes\n");
            output.append("   \u21b3 Is directory: Yes\n");
            output.append("   \u21b3 Readable: Yes\n\n");
            return validatedSource;
        } catch (SecurityException e) {
            output.append("   🔴 Source directory: ").append(source).append("\n");
            output.append("   \u21b3 Error: ").append(e.getMessage()).append("\n\n");
            return null;
        }
    }

    private Path appendDestinationCheck(StringBuilder output, String destination, Path validatedSource) {
        if (destination == null || destination.isBlank()) {
            output.append("   ⚪ Destination directory: Not specified\n\n");
            return null;
        }
        if (validatedSource != null) {
            try {
                Path validatedDestination = PathSanitizer.validateDestination(destination,
                        validatedSource.getParent() != null ? validatedSource.getParent() : validatedSource);
                output.append("   🟢 Destination directory: ").append(destination).append("\n");
                output.append("   \u21b3 Exists: ");
                File destFile = new File(destination);
                output.append(destFile.exists() ? "Yes" : "No (will be created if needed)").append("\n");
                output.append("   \u21b3 Is directory: ")
                        .append(destFile.exists() && destFile.isDirectory() ? "Yes" : "No").append("\n");
                output.append("   \u21b3 Writable: Assuming yes if parent directory is accessible\n\n");
                return validatedDestination;
            } catch (SecurityException e) {
                output.append("   🔴 Destination directory: ").append(destination).append("\n");
                output.append("   \u21b3 Error: ").append(e.getMessage()).append("\n\n");
                return null;
            }
        }
        try {
            Path tempDest = Paths.get(destination).toAbsolutePath().normalize();
            if (Files.exists(tempDest)) {
                if (Files.isDirectory(tempDest)) {
                    output.append("   🟢 Destination directory: ").append(destination).append("\n");
                    output.append("   \u21b3 Exists: Yes\n");
                    output.append("   \u21b3 Is directory: Yes\n");
                    output.append("   \u21b3 Writable: Assuming yes\n\n");
                    return tempDest;
                }
                output.append("   🔴 Destination directory: ").append(destination).append("\n");
                output.append("   \u21b3 Error: Path exists but is not a directory\n\n");
                return null;
            }
            output.append("   🟡 Destination directory: ").append(destination).append("\n");
            output.append("   \u21b3 Exists: No (would need to be created)\n");
            output.append("   \u21b3 Note: Parent directory must be writable for creation\n\n");
            return tempDest;
        } catch (Exception e) {
            output.append("   🔴 Destination directory: ").append(destination).append("\n");
            output.append("   \u21b3 Error: Invalid path - ").append(e.getMessage()).append("\n\n");
            return null;
        }
    }

    private void appendValkeyStateHealth(StringBuilder output, Path validatedSource,
                                         Path validatedDestination) {
        if (validatedSource == null || validatedDestination == null || stateRepository == null) {
            return;
        }
        try {
            ValkeyResult<Boolean> pingCheck = stateRepository.ping();
            if (pingCheck.isSuccess() && Boolean.TRUE.equals(pingCheck.getValue())) {
                output.append("3. VALKEY STATE HEALTH\n");
                if (stateRepository instanceof ValkeyStateService valkeyService) {
                    appendSessions(output, valkeyService);
                }
                output.append("   ℹ️  Detailed file orphan/unindexed checks require an active sync session\n");
                output.append("   ℹ️  Run a sync operation first, then use doctor to check that session's state\n\n");
            } else {
                output.append("3. VALKEY STATE HEALTH\n");
                output.append("   🔴 Skipped - Valkey not connected\n\n");
            }
        } catch (Exception e) {
            output.append("3. VALKEY STATE HEALTH\n");
            output.append("   🔴 Error checking Valkey state: ").append(e.getMessage()).append("\n\n");
        }
    }

    private void appendSessions(StringBuilder output, ValkeyStateService valkeyService) {
        Set<String> sessionIds = valkeyService.listSessionIds();
        output.append("   Session count: ").append(sessionIds.size()).append("\n");
        if (sessionIds.isEmpty()) {
            output.append("   ℹ️  No active sessions found\n\n");
            return;
        }
        output.append("   Sessions found: ").append(String.join(", ", sessionIds)).append("\n");
        long now = System.currentTimeMillis();
        for (String sessionId : sessionIds) {
            Map<String, String> metadata = valkeyService.getSessionMetadata(sessionId);
            String status = metadata.getOrDefault("status", "UNKNOWN");
            String startTimeStr = metadata.getOrDefault("startTime", "0");
            try {
                long startTime = Long.parseLong(startTimeStr);
                long age = now - startTime;
                if ("STARTED".equals(status) && age > STALE_SESSION_THRESHOLD_MS) {
                    output.append("   ⚠️  WARNING: Session ")
                            .append(sessionId.substring(0, Math.min(8, sessionId.length())))
                            .append("... appears stale (started ")
                            .append(age / (60 * 60 * 1000)).append(" hours ago)\n");
                }
            } catch (NumberFormatException e) {
                LOG.debug("Ignoring invalid start time '{}' for session {}",
                        startTimeStr, sessionId, e);
            }
        }
        output.append("\n");
    }

    private void appendCaseSensitivityCheck(StringBuilder output) {
        output.append("4. FILESYSTEM CASE SENSITIVITY\n");
        try {
            boolean caseSensitive = isCaseSensitive(Path.of(System.getProperty("java.io.tmpdir")));
            if (caseSensitive) {
                output.append("   🟢 Filesystem is case-sensitive\n");
                output.append("   \u21b3 Filenames: 'File.txt' and 'file.txt' are treated as different\n");
            } else {
                output.append("   🟡 Filesystem is case-insensitive\n");
                output.append("   \u21b3 Filenames: 'File.txt' and 'file.txt' are treated as the same\n");
                output.append("   ⚠️  WARNING: This may cause issues when syncing between case-sensitive and case-insensitive filesystems\n");
            }
            output.append("\n");
        } catch (Exception e) {
            output.append("   🔴 Unable to determine case sensitivity: ").append(e.getMessage()).append("\n\n");
        }
    }

    /**
     * Probes the given directory to determine whether its filesystem treats
     * names differing only by case as the same file.
     */
    static boolean isCaseSensitive(Path tempRoot) throws IOException {
        Path probeDir = Files.createTempDirectory(tempRoot, "local-photo-sync-case-");
        try {
            Path mixedCase = probeDir.resolve("CaseProbe.tmp");
            Files.createFile(mixedCase);
            boolean caseSensitive = !Files.exists(probeDir.resolve("caseprobe.tmp"));
            return caseSensitive;
        } finally {
            Files.deleteIfExists(probeDir.resolve("caseprobe.tmp"));
            Files.deleteIfExists(probeDir.resolve("CaseProbe.tmp"));
            Files.deleteIfExists(probeDir);
        }
    }
}
