# CLI Reference

`local-photo-sync` uses Spring Shell 4. It exposes two commands: `sync` and `doctor`.

## Starting the CLI

### Interactive shell

```bash
java -jar target/local-photo-sync-1.0.0-SNAPSHOT.jar
```

```text
shell:> help
shell:> help sync
shell:> sync <source> <destination> [options]
shell:> doctor [options]
shell:> exit
```

### Non-interactive command script

Create a command file containing the command(s) followed by `exit`, then run:

```bash
cat > /tmp/photo-sync-commands.txt <<'EOF'
sync /path/to/source /path/to/destination --execute
exit
EOF

java -Dspring.shell.interactive.enabled=false \
  -jar target/local-photo-sync-1.0.0-SNAPSHOT.jar \
  @/tmp/photo-sync-commands.txt
```

## `sync` Command

Synchronizes media files from a source directory into a date-based destination structure.

### Syntax

```text
sync <source> <destination> [options]
```

### Arguments

| Argument | Required | Description |
|----------|----------|-------------|
| `<source>` | Yes | Existing source directory containing media files |
| `<destination>` | Yes | Target directory for organized media |

### Options

| Option | Default | Description |
|--------|---------|-------------|
| `--dry-run` | `false` | Preview changes without executing; when `true`, `--execute` is ignored |
| `--execute` | `false` | Execute the sync operation and copy files |
| `--undated-folder` | `undated` when omitted | Folder name for files without date metadata |
| `--skip-undated` | `false` | Skip files without date metadata |
| `--clear-state` | `false` | Ask the state repository to clear its state before syncing |
| `--use-valkey` | `false` | Enable Valkey state persistence when the server is reachable |
| `--log-level` | `INFO` | Logging level (`DEBUG`, `INFO`, `WARN`, `ERROR`) |
| `--log-file` | `null` | Path to an additional log file; `null` or blank keeps console only |
| `--resume-session` | `false` | Resume an existing session instead of creating a new one |
| `--find-dupes` | `false` | Find perceptual-hash duplicates among media files |
| `--dupe-threshold` | `10` | Hamming distance threshold for perceptual-hash matching |

### `sync` Behavior

- `--execute` defaults to `false`, so the command previews without copying unless
  `--execute` is present. `--dry-run` also forces preview mode even if `--execute` is set.
- `--resume-session` and `--clear-state` are mutually exclusive; using both returns an error.
- Paths and folder names are validated with `PathSanitizer` before syncing.
- `--use-valkey` checks connectivity first. If Valkey is unreachable, the CLI reports
  `STATELESS MODE` and continues without state persistence.
- `--log-file` accepts an absolute or relative path; parent directories are created when possible.
- `--clear-state` calls `SyncStateRepository.flushDb()`. In the current implementation
  `ValkeyStateService.flushDb()` is a no-op placeholder (tracked by issue #208).
- The session ID is derived deterministically from the canonical source and destination paths.

### Examples

**Preview a sync (no files copied):**

```text
sync /Users/bruno/Pictures/Import /Users/bruno/Pictures/Organized
```

**Execute a sync:**

```text
sync /Users/bruno/Pictures/Import /Users/bruno/Pictures/Organized --execute
```

**Collect undated files in a custom folder:**

```text
sync /src /dest --undated-folder "Review_Needed" --execute
```

**Skip files that have no date:**

```text
sync /src /dest --skip-undated --execute
```

**Use Valkey persistence and resume a session:**

```text
sync /src /dest --execute --use-valkey --resume-session
```

**Find potential duplicates:**

```text
sync /src /dest --find-dupes --dupe-threshold 10
```

**Debug logging to a file:**

```text
sync /src /dest --execute --log-level DEBUG --log-file /tmp/photo-sync.log
```

**Combined example:**

```text
sync /media/import /media/organized --execute --use-valkey --undated-folder "To_Review" --log-level INFO --log-file sync.log
```

### Output

The command reports:

- `Found N files in source folder`
- A final statistics line: `Found N files: X copied, Y skipped, Z errors`
- Optional perceptual duplicate pairs when `--find-dupes` is set
- `Error: <message>` when validation or execution fails
- Valkey connection status (`Connected`, `Disconnected`, or `Disabled`) when applicable

## `doctor` Command

Audits environment health and prints a report.

### Syntax

```text
doctor [--source <source>] [--destination <destination>]
```

### Options

| Option | Required | Description |
|--------|----------|-------------|
| `--source` | No | Source directory to validate |
| `--destination` | No | Destination directory to validate |

The report includes:

1. Valkey connection status
2. Source and destination path checks
3. Valkey session health (when connected and paths are valid)
4. Filesystem case-sensitivity check

### Example

```text
doctor --source /Users/bruno/Pictures/Import --destination /Users/bruno/Pictures/Organized
```
