# Testing Guidelines

## Running Tests

```bash
mvn test
mvn verify
```

JaCoCo HTML and CSV reports are generated under `target/site/jacoco/`.

## Testing Categories

### Unit Tests
Services are tested in isolation with filesystem and repository dependencies mocked where
appropriate, and with temporary directories for real file operations.

### Integration Tests
Workflow tests exercise `SyncService` together with real `FileCopyService` instances and
temporary directories. The CLI regression script under `scripts/` exercises the packaged
application against test fixtures; see `QA_BLUEPRINT.md`.

## Coverage Target

**Target: 80% line coverage.** The current project-wide coverage is below this target;
enforcement and CI gating are tracked by issue #207. Run `mvn test` and inspect
`target/site/jacoco/index.html` for current per-class coverage.

## Test Scenarios

### Date Extraction
- Supported filename date formats and invalid dates
- WhatsApp filename detection
- Media type detection (photo vs video)

### EXIF and Metadata Handling
- Reading EXIF dates from images
- Reading video creation dates
- Harmonizing EXIF dates when enabled
- Handling missing, empty, or corrupt files gracefully

### File Operations
- Correct destination path generation based on date, media type, and WhatsApp flag
- Duplicate/existing file handling without overwriting
- Folder structure creation only when needed
- Temporary file cleanup on failures
- Checksum matching and file attribute preservation

### File Discovery
- Finding media files in directories
- Filtering by supported extensions and hidden/empty files
- Recursive directory scanning
- Handling missing or empty directories

### Workflow Orchestration
- Full synchronization flow in dry-run and execute modes
- Date resolution priority
- Undated files, skipped files, and copy failures
- State repository updates in Valkey mode and stateless mode
- Statistics collection and reporting

## Test Data

Dedicated repository fixtures live in `test-dataset/source/`. Tests that modify files use
JUnit `@TempDir` so they never mutate tracked fixture data.

Fixture cases cover:
- Dated photo/video/WhatsApp/undated filenames
- Files with matching, mismatched, and missing EXIF dates
- Unsupported files and nested directories
- Special characters and duplicate filenames

## Best Practices

1. **Independent tests**: Each test sets up and cleans up its own state.
2. **Descriptive names**: Test names describe the behavior under test.
3. **Single responsibility**: Keep assertions focused and failure diagnosis clear.
4. **Arrange-Act-Assert**: Follow the AAA pattern consistently.
5. **Edge cases**: Test boundaries, empty values, invalid inputs, and failure paths.
6. **No sleeps**: Use latches or deterministic mocks instead of timing-based synchronization.
7. **Mock only boundaries**: Prefer real temporary files over mocking the filesystem where practical.
