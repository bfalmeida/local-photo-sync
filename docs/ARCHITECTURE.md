# local-photo-sync - Architecture

## Technology Stack

| Component | Technology |
|-----------|------------|
| Language | Java 21 |
| Build Tool | Maven |
| Framework | Spring Boot 3.5.16 |
| CLI | Spring Shell 4.0.3 |
| Metadata | metadata-extractor 2.21.0, Apache Commons Imaging |
| State Store | Valkey/Redis via Spring Data Redis (Lettuce) |
| Testing | JUnit 5, Mockito, AssertJ |
| Coverage | JaCoCo 0.8.11 |

## Package Organization

```
com.github.bfalmeida.photosync
├── PhotosyncApplication.java   # Spring Boot entry point
├── Main.java                   # Application context launcher
├── SystemBootstrap.java        # Startup status logging
├── cli/
│   ├── SyncCommand.java        # `sync` and `doctor` Spring Shell commands
│   └── DoctorReportService.java
├── config/
│   ├── RedisConfig.java        # Valkey/Redis connection factory
│   └── SyncProperties.java     # Sync settings record
├── model/
│   ├── CopyResult.java
│   ├── HealthStatus.java
│   ├── MediaFile.java
│   ├── MediaType.java
│   ├── SyncSettings.java
│   └── SyncStatistics.java
└── service/
    ├── ExifMetadataService.java
    ├── FileCopyService.java
    ├── FilenameDateExtractor.java
    ├── HashingService.java
    ├── HealthMonitorService.java
    ├── MediaFileScanner.java
    ├── NoOpSyncStateRepository.java
    ├── PathSanitizer.java
    ├── PerceptualHashService.java
    ├── SyncEventBus.java
    ├── SyncService.java
    ├── SyncStateRepository.java
    ├── ValkeyError.java
    ├── ValkeyResult.java
    └── ValkeyStateService.java
```

There are no separate `health/` or `util/` packages; health monitoring lives in
`service/` and `model/`, and filesystem helpers are static methods on `PathSanitizer`.

## Service Responsibilities

### `MediaFileScanner`
- Recursively walks the source directory.
- Filters hidden files, unsupported extensions, and zero-byte or vanished files.
- Recognizes photo extensions (`jpg`, `jpeg`, `png`, `gif`, `bmp`, `heic`, `heif`) and
  video extensions (`mp4`, `mov`, `avi`, `mkv`, `wmv`) case-insensitively.
- Produces `MediaFile` records with `MediaType`; dates are filled by the orchestrator.

### `FilenameDateExtractor`
- Extracts year and month from supported filename patterns (`YYYY-MM-DD_HH-MM-SS`,
  `IMG-YYYYMMDD-WA####`, `IMG_YYYYMMDD_HHMMSS`, `VID_YYYYMMDD_HHMMSS`).
- Detects WhatsApp filenames via the `IMG-YYYYMMDD-WA####` pattern.
- Caches results in an LRU-style map bounded to 1000 entries.

### `ExifMetadataService`
- Reads image EXIF dates and MP4/MOV creation times.
- Can write EXIF dates for JPEG images during date harmonization when enabled via
  `SyncSettings.modifySource`; the current CLI constructs `modifySource=false`.
- Returns empty results when files are missing, unreadable, or have no metadata.

### `FileCopyService`
- Resolves destination paths from date, media type, WhatsApp flag, and configured folder names.
- Copies to a temporary file in the destination directory, verifies SHA-256 content hash,
  then publishes to the final path without overwriting an existing destination file.
- Cleans up temporary files on failure and returns `SUCCESS`, `SKIPPED`, or `ERROR`.

### `HashingService`
- Computes SHA-256 hashes used for copy verification and session duplicate tracking.

### `PerceptualHashService`
- Computes image hashes and reports candidate duplicate pairs using a configurable
  Hamming-distance threshold.

### `SyncService`
- Orchestrates scan, date resolution, optional state checks, copy, and state updates.
- Uses a bounded `ThreadPoolExecutor` sized by `sync.threads`.
- Resolves dates in this order: filename pattern, embedded metadata, filesystem creation
  time. When `--skip-undated` is set, files with no filename or embedded metadata date are
  skipped rather than copied to the undated folder.
- Publishes progress and log events through `SyncEventBus`.
- Handles `--use-valkey` state operations through `SyncStateRepository`, logging failures
  without aborting the file operation.

### `ValkeyStateService` / `NoOpSyncStateRepository`
- `ValkeyStateService` implements session lifecycle, processed/hash/skip/error/stat updates,
  and connectivity checks using namespace-prefixed keys. See
  [Valkey Integration](VALKEY_INTEGRATION.md).
- `NoOpSyncStateRepository` is selected when `valkey.enabled=false`; it returns successful
  no-op results so the sync engine can run without persistence.

### `HealthMonitorService`
- Runs a scheduled health poll every 30 seconds.
- Checks Valkey ping status and disk usage on `HEALTH_CHECK_DISK_PATH` /
  `health.check.disk.path` (default `/`).
- Publishes health results as `SyncEventBus` log events.

### `DoctorReportService`
- Builds the text report returned by the `doctor` command: Valkey connectivity, source/destination
  checks, session health, and case-sensitivity information.

### `PathSanitizer`
- Validation and sanitization helpers: `validateDirectory()`, `validateDestination()`,
  `validateWithinBase()`, `validateFolderName()`, and `sanitizeFilename()`.
- Blocks path traversal and encoded traversal, and returns normalized absolute paths.

### `SyncEventBus`
- In-process event bus with `subscribe`, `publish`, `publishLog`, and `publishProgress`.
- Event types: `PROGRESS`, `LOG`, `COMPLETE`, `ERROR`.

## Data Flow

```
Spring Shell command (SyncCommand)
              │
              ▼
      Path validation (PathSanitizer)
              │
              ▼
         SyncService
   ┌──────────┼──────────────┐
   ▼          ▼              ▼
MediaFile  FilenameDate   ExifMetadata
Scanner    Extractor      Service
   │          └──────┬───────┘
   └─────────────────┼───────────────┐
                     ▼               ▼
              FileCopyService   SyncStateRepository
                     │          (Valkey or NoOp)
                     ▼
                File system
```

## Date Resolution Priority

1. **Filename date** — year and month from a supported filename pattern; day is normalized
   to the first of the month.
2. **Embedded metadata** — image EXIF date or MP4/MOV creation time.
3. **Filesystem creation time** — used when no filename or embedded date exists and
   `--skip-undated` is not set.
4. **Undated handling** — when no date is available, files go to the configured undated
   folder; with `--skip-undated`, they are skipped instead.

## WhatsApp Detection

Filenames matching `IMG-YYYYMMDD-WA####` are marked as WhatsApp media. Their destination
gains a `WhatsApp/` subfolder, both in dated `YYYY/MM/Photos` or `YYYY/MM/Videos` paths
and beneath the undated folder.

## Configuration

- `src/main/resources/application.yml` supplies defaults for `valkey.*`, `sync.*`, and logging.
- `SyncCommand` builds an immutable `SyncSettings` record from CLI arguments and options.
- `SyncProperties` is a validated configuration record for folder names, thread count,
  and task timeout.
