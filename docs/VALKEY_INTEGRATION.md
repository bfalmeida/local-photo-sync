# Valkey Integration for State Management

## Overview

`local-photo-sync` can use Valkey (Redis-compatible) to track processed files,
session metadata, and counters. State persistence is opt-in from the CLI via
`--use-valkey` and is used only when the initial connectivity check succeeds.

The state backend implements the `SyncStateRepository` interface. When
`valkey.enabled=false`, Spring selects `NoOpSyncStateRepository` instead.

## Design Goals

- **Resume capability**: skip files already marked processed in a session.
- **At-least-once processing**: mark a file processed only after a successful copy.
- **Per-session isolation**: each session has its own processed, hash, skipped, error,
  and statistics keys.
- **Graceful degradation**: state failures are logged and sync continues; the CLI falls
  back to stateless mode if Valkey is unreachable at startup.
- **Configurable connection details**: host, port, credentials, namespace, and enablement
  come from configuration/environment variables.

## Key Schema

All keys are prefixed with the configured namespace, `local-photo-sync:` by default.
In the schemas below, `{ns}` means the configured namespace and `{session_id}` is the
session identifier.

### 1. Session Metadata
**Key**: `{ns}session:{session_id}`
**Type**: Hash
**Fields**:
- `source`: source directory path string.
- `destination`: destination directory path string.
- `status`: `STARTED`, `RESUMED`, or `COMPLETED`.
- `startTime`: epoch milliseconds when the session was created.
- `resumeTime`: epoch milliseconds added when an existing session is resumed.

`createSession(sessionId, source, destination, append)`:
- If `append` is `true` and the session key already exists, sets `status=RESUMED` and
  `resumeTime=<now>`.
- Otherwise writes `source`, `destination`, `status=STARTED`, and `startTime=<now>`.

### 2. Processed Files
**Key**: `{ns}session:{session_id}:processed`
**Type**: Hash
**Field**: relative source path
**Value**: JSON-like metadata string containing `hash`, `movedAt` (epoch ms), and
optional `destination`, `size`, `createdAt`, and `modifiedAfterTransfer`.

Used by:
- `isProcessed(sessionId, relativePath)` via `HEXISTS`.
- `markAsProcessedWithMetadata(...)` via `HSET`.

### 3. Session File Hashes
**Key**: `{ns}session:{session_id}:hashes`
**Type**: Set
**Members**: file content hashes for files marked processed in this session.

Used by:
- `markAsProcessedWithMetadata(...)` via `SADD`.
- `isDuplicate(sessionId, fileHash)` via `SISMEMBER`.
- `getProcessedFileHashes(sessionId)` via `SMEMBERS`.

Duplicate detection is per session, not global across sessions.

### 4. Errors
**Key**: `{ns}session:{session_id}:errors`
**Type**: Hash
**Field**: relative source path
**Value**: error message.

Used by `markAsError(...)` via `HSET`.

### 5. Skipped Files
**Key**: `{ns}session:{session_id}:skipped`
**Type**: Hash
**Field**: relative source path
**Value**: `<reason>|<epochMillis>`.

Used by `markAsSkipped(...)` via `HSET`. Current reasons include `Duplicate` and `Undated`.

### 6. Session Statistics
**Key**: `{ns}session:{session_id}:stats`
**Type**: Hash
**Fields**: `copied`, `skipped`, `errors`.

Used by `incrementStat(sessionId, statName)` via `HINCRBY`. Counters are not initialized
up front; the first increment creates them.

### 7. Last Processed File
**Key**: `{ns}session:{session_id}:last_file`
**Type**: String
**Value**: relative source path.

Used by `updateLastProcessedFile(...)` via `SET`.

## Status Values

Session status is one of:
- `STARTED`: session created.
- `RESUMED`: existing session resumed with `--resume-session`.
- `COMPLETED`: sync finished and `updateSessionStatus(sessionId, "COMPLETED")` succeeded.

There are no `IN_PROGRESS` or `FAILED` statuses in the current implementation.

## Error Codes

State operations return `ValkeyResult<T>` with a `ValkeyError` code on failure:

`CONNECTION_FAILED`, `SESSION_CREATE_FAILED`, `PROCESSED_CHECK_FAILED`,
`PROCESSED_MARK_FAILED`, `ERROR_RECORD_FAILED`, `SKIP_RECORD_FAILED`,
`DUPLICATE_CHECK_FAILED`, `LAST_FILE_UPDATE_FAILED`, `STATUS_UPDATE_FAILED`,
`STAT_INCREMENT_FAILED`, `FLUSH_FAILED`, `UNKNOWN`.

`SyncService` logs failed state calls but continues processing files.

## Configuration

| Property | Default | Description |
|----------|---------|-------------|
| `valkey.host` | `127.0.0.1` | Hostname of the Valkey server (`VALKEY_HOST`) |
| `valkey.port` | `6379` | Port of the Valkey server (`VALKEY_PORT`) |
| `valkey.user` | *(empty)* | Optional ACL username |
| `valkey.password` | *(empty)* | Optional authentication password |
| `valkey.namespace` | `local-photo-sync:` | Prefix applied to every state key |
| `valkey.enabled` | `true` | Set to `false` to use `NoOpSyncStateRepository` |

Connection settings are loaded by `RedisConfig` and `ValkeyStateService` from
`application.yml` or environment variables.

## Workflow

### Starting a Sync

1. `SyncCommand` derives a deterministic session ID from the canonical
   `source->destination` path pair.
2. If `--use-valkey` is set, the CLI pings Valkey. On failure it prints the error and
   continues in stateless mode.
3. `SyncService` calls `createSession(..., resumeSession)`. A failed session creation
   is logged and an `ERROR` event is published, but the sync still runs.
4. If `--resume-session` is set, `SyncService` logs `Resuming session`.

### Processing Files

When state is enabled, `SyncService` applies these steps for each file:

1. **Processed check**: `isProcessed(sessionId, relativePath)`.
   - If `true`: increment `skipped` stat and skip the file.
2. **Hash check**: calculate SHA-256, then `isDuplicate(sessionId, hash)`.
   - If `true`: increment `skipped` stat, call `markAsSkipped(..., "Duplicate")`, and skip.
3. **Undated skip**: if `--skip-undated` and no date is available:
   - increment `skipped` stat and call `markAsSkipped(..., "Undated")`.
4. **Copy result handling**:
   - `SUCCESS`: `markAsProcessedWithMetadata(...)`, `updateLastProcessedFile(...)`,
     increment `copied` stat.
   - `SKIPPED` (destination exists): increment `skipped` stat.
   - `ERROR`: increment `errors` stat and `markAsError(..., "File copy failed")`.
5. **Unexpected exception**: increment in-memory error count, publish a log event, and
   attempt `markAsError(...)` with the exception message.

Dry-run mode does not call processed/mark state updates, so a later execute run will not
skip previewed files.

### Completing a Sync

After all file tasks finish, `SyncService` calls
`updateSessionStatus(sessionId, "COMPLETED")` when state is enabled.

### Resuming a Sync

Pass `--resume-session` with `--use-valkey`. If the derived session key already exists,
its status becomes `RESUMED` and `resumeTime` is updated; processing then uses the
existing processed set and hash set to skip previously copied files.

### Clearing State

`--clear-state` calls `SyncStateRepository.flushDb()`. In the current implementation
`ValkeyStateService.flushDb()` logs a message and returns success without modifying
data (a no-op placeholder tracked by issue #208). `--clear-state` and
`--resume-session` cannot be combined.
