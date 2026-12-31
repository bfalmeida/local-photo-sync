# local-photo-sync - Task List

A command-line application to organize photos and videos by extracting dates from
filenames and embedded metadata.

## Project Overview

- **Language**: Java 21
- **Build Tool**: Maven
- **Framework**: Spring Boot 3.5.16 (CLI only, no web)
- **CLI**: Spring Shell 4.0.3
- **Package**: `com.github.bfalmeida.photosync`
- **Version**: `1.0.0-SNAPSHOT`

---

## Phase 1: Project Foundation

### TASK-001: Initialize Maven Project
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Project builds successfully
- [x] Standard Maven directory structure
- [x] Application entry point configured
- [x] Project compiles without errors
- [x] Application starts and exits cleanly

### TASK-002: Configure Spring Shell CLI
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Interactive shell prompt available when running the application
- [x] Help lists the `sync` and `doctor` commands
- [x] Shell exits cleanly with the `exit` command

### TASK-003: Configure Logging
**Status**: DONE | **Priority**: MEDIUM

**Acceptance Criteria**:
- [x] Log level configurable via configuration and `--log-level`
- [x] Console output with colored log levels
- [x] Optional `--log-file` output
- [x] Rolling file configuration for production profile

---

## Phase 2: Core CLI Commands

### TASK-004: Define Sync Command Structure
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Command accepts source and destination arguments
- [x] Dry-run behavior by default when `--execute` is absent
- [x] `--execute` performs actual copies
- [x] Options for undated files, Valkey state, and logging
- [x] Duplicate-detection options (`--find-dupes`, `--dupe-threshold`)
- [x] Path validation before operation
- [x] Summary output for found, copied, skipped, and error counts

### TASK-004b: Make log-level and log-file optional
**Status**: DONE | **Priority**: MEDIUM

**Acceptance Criteria**:
- [x] Log level defaults to `INFO`
- [x] Log file is optional and defaults to console-only behavior

---

## Phase 3: Core Services

### TASK-005: Implement File Scanner Service
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Recursively scan the source directory
- [x] Filter by supported photo/video extensions case-insensitively
- [x] Stream-based scanning and list conversion
- [x] Skip hidden files, unsupported extensions, and empty files

### TASK-005b: Implement Scan-Only Access
**Status**: DONE | **Priority**: MEDIUM

**Acceptance Criteria**:
- [x] `MediaFileScanner.scan()`, `scanToList()`, and `countScannedFiles()` provide scan-only access
- [x] Scanned files include path, filename, and media type

### TASK-006: Implement Date Extraction Service
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Supported filename date patterns are parsed
- [x] Year and month are extracted; invalid months are rejected
- [x] Empty/null filenames return no date
- [x] WhatsApp filenames (`IMG-YYYYMMDD-WA####`) are detected
- [x] Filename parsing tests cover supported patterns

### TASK-007: Implement EXIF Metadata Service
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Read image EXIF dates (`DateTimeOriginal` / `DateTime`)
- [x] Read video creation dates from MP4/MOV metadata
- [x] Harmonize JPEG EXIF date when requested via `SyncSettings.modifySource`
- [x] Missing or unreadable metadata returns empty results without failing
- [x] EXIF and video metadata tests cover missing/empty/unusual inputs

### TASK-008: Implement File Copy Service
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Copy files to year/month/Photos or Videos folders
- [x] Place WhatsApp files in a `WhatsApp/` subfolder
- [x] Skip existing destination files without overwriting or renaming
- [x] Create folder structure only when needed
- [x] Copy through a temp file with checksum verification and atomic publish fallback
- [x] Return `SUCCESS`, `SKIPPED`, or `ERROR`

### TASK-009: Implement Main Sync Orchestrator
**Status**: DONE | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Orchestrate scanning, metadata resolution, and file copying
- [x] Resolve dates from filename, then embedded metadata, then filesystem timestamp
- [x] Handle undated files with `--undated-folder` or `--skip-undated`
- [x] Collect and report statistics
- [x] Continue on non-fatal per-file errors
- [x] Publish progress and log events

---

## Phase 3.5: Hardening & Refinements

### TASK-014: Improve Null Handling
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #30

**Acceptance Criteria**:
- [x] Parsing boundaries handle null/empty values
- [x] CLI input validation prevents null propagation

### TASK-015: Unify Media Path Logic
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #33

**Acceptance Criteria**:
- [x] `MediaType` determines photo/video destination folders
- [x] WMV and other supported extensions are handled

### TASK-016: Fix Destination Path Previews
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #32

**Acceptance Criteria**:
- [x] Destination resolution is shared by preview and copy paths
- [x] Undated folder does not override dated layout

### TASK-017: Implement `skipUndated` Filtering
**Status**: DONE | **Priority**: LOW | **Issue**: #34

**Acceptance Criteria**:
- [x] Files without a usable date are skipped when `skipUndated` is true
- [x] `SyncService` does not copy skipped undated files

### TASK-018: Sync WhatsApp Folder Logic
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #37

**Acceptance Criteria**:
- [x] Destination paths include `WhatsApp/` where applicable
- [x] Logic matches destination documentation and copy tests

### TASK-019: Fix Logback Configuration
**Status**: IN PROGRESS | **Priority**: LOW | **Issue**: #36

**Acceptance Criteria**:
- [ ] Default profile defines all appenders referenced by the root logger
- [ ] No warnings about undefined appenders on startup
- [ ] Follow-up tracked by issue #217

### TASK-020: Integrate JaCoCo Coverage
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #35

**Acceptance Criteria**:
- [x] JaCoCo plugin configured in `pom.xml` (0.8.11)
- [x] Coverage report generated after tests
- [x] Report available at `target/site/jacoco/index.html`

### TASK-021: Enhance DateInfo Testing
**Status**: DONE | **Priority**: LOW | **Issue**: #38

**Acceptance Criteria**:
- [x] `DateInfo` year/month and WhatsApp flag behavior covered
- [x] Undated folder behavior covered through path resolution tests

### TASK-022: Add Unit Test Coverage
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #41

**Acceptance Criteria**:
- [x] Scanner, path resolver, and sync service tests added
- [x] Full test suite compiles and passes

### TASK-023: Add Static Analysis Tools
**Status**: DONE | **Priority**: MEDIUM | **Issue**: #42

**Acceptance Criteria**:
- [x] SpotBugs configured in `pom.xml`
- [x] Checkstyle configured in `pom.xml`
- [x] PMD configured with check/CPD/report goals
- [x] Tools run during Maven build (gating tracked separately by #207)

---

## Phase 4: Quality & Testing

### TASK-010: Create Test Dataset
**Status**: IN PROGRESS | **Priority**: MEDIUM

**Acceptance Criteria**:
- [x] Representative dated photo/video/WhatsApp/undated filenames exist under `test-dataset/source`
- [ ] Non-empty valid media fixtures for every case (tracked by issue #219)
- [ ] EXIF variants with matching and mismatched dates (tracked by issue #219)

### TASK-011: Write Unit Tests
**Status**: IN PROGRESS | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Tests for filename date extraction and WhatsApp detection
- [x] Tests for EXIF and video metadata handling
- [x] Tests for file copying, duplicate handling, and folder creation
- [x] Tests for media discovery and sync orchestration
- [ ] Minimum 80% line coverage across all services (tracked by issue #207)

### TASK-013: Final Integration Test
**Status**: IN PROGRESS | **Priority**: HIGH

**Acceptance Criteria**:
- [x] Dry-run produces no destination files
- [x] Execute creates the expected directory structure and separates media types
- [x] WhatsApp routing and existing-destination skipping are tested
- [x] EXIF harmonization behavior is tested at the service level
- [x] Summary statistics are verified in orchestrator tests
- [ ] Reliable end-to-end CLI regression suite (tracked by issue #220)

---

## Phase 5: Documentation

### TASK-012: Update README.md
**Status**: DONE | **Priority**: MEDIUM

**Acceptance Criteria**:
- [x] Build and run instructions
- [x] All `sync` and `doctor` CLI options documented
- [x] Example commands and expected behavior
- [x] Configuration properties explained
- [x] System requirements listed

### Documentation Alignment Follow-up
- [x] CLI reference expanded with option tables and examples
- [x] Architecture document matches current packages and technology versions
- [x] Valkey integration document matches actual key schema, statuses, and error codes
- [x] QA blueprint/protocol aligned with regression-suite scope
- [x] Obsolete Swing migration backlog removed

---

## Phase 6: Valkey Integration

**Status**: IMPLEMENTED

- [x] Namespace-prefixed session metadata, processed, hashes, errors, skipped, stats,
      and last-file keys
- [x] Session create/resume/complete workflow with `STARTED`/`RESUMED`/`COMPLETED`
- [x] CLI connectivity check with stateless fallback when Valkey is unreachable
- [x] `NoOpSyncStateRepository` for `valkey.enabled=false`
- [x] Doctor report for Valkey connectivity and session health

---

## Project Metadata

| Property | Value |
|----------|-------|
| Language | Java 21 |
| Build Tool | Maven |
| Framework | Spring Boot 3.5.16 |
| CLI | Spring Shell 4.0.3 |
| Package | `com.github.bfalmeida.photosync` |
| Version | `1.0.0-SNAPSHOT` |
| Coverage Target | 80%+ line coverage |

---

## Default Behaviors

- **Dry-run**: active whenever `--execute` is absent; `--dry-run` also forces preview mode
- **Duplicate handling**: existing destination files are skipped without renaming; Valkey sessions also skip repeated content hashes
- **Undated files**: placed directly in `--undated-folder` (default `undated`) unless `--skip-undated` is set
- **WhatsApp detection**: `IMG-YYYYMMDD-WA####` filenames route through a `WhatsApp/` subfolder

---

## Version History

| Date | Version | Notes |
|------|---------|-------|
| 2026-03-22 | 1.0.0 | Initial functional task list created |
| 2026-06-12 | 1.0.0 | Added Valkey integration phase |
| 2026-10-11 | 1.0.0-SNAPSHOT | Security hardening and dependency updates (PathSanitizer, jakarta.annotation-api, commons-imaging) |
| 2026-10-11 | 1.0.0-SNAPSHOT | MediaType unification and destination preview fixes |
| 2026-10-12 | 1.0.0-SNAPSHOT | JaCoCo, SpotBugs, Checkstyle, and PMD configured |
| 2026-10-13 | 1.0.0-SNAPSHOT | `doctor` health report command added |
| 2026-12-31 | 1.0.0-SNAPSHOT | Documentation aligned with current CLI, architecture, Valkey schema, and test scope |
