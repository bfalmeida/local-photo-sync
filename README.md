# local-photo-sync

A command-line application to organize photos and videos by extracting dates from filenames and embedded metadata.

## 🌟 Features

- **Date-Driven Organization**: Sorts files into a `YYYY/MM/` directory structure.
- **Smart Detection**:
    - Separates **Photos** and **Videos** into distinct folders.
    - Detects WhatsApp media from its filename pattern and places it in a `WhatsApp/` subfolder.
- **Robust Date Extraction**:
    - Uses filename patterns as the primary source of truth.
    - Falls back to **EXIF / video creation metadata**, then the filesystem creation timestamp.
- **Safety First**:
    - **Dry-run is the default**: no files are copied unless `--execute` is supplied.
    - Temporary-file copy with checksum verification and non-overwriting publish.
    - **Path validation** via `PathSanitizer` for source, destination, folder, and filenames.
- **CLI Interface**: Powered by Spring Shell with `sync` and `doctor` commands.

---

## 🚀 Quick Start

### Requirements
- **Java 21**
- **Maven 3.9+**
- **Valkey/Redis** (optional; used only when `--use-valkey` is requested and reachable)

### Build and Run

```bash
# 1. Build the project
mvn clean package

# 2. Start the interactive Spring Shell
java -jar target/local-photo-sync-1.0.0-SNAPSHOT.jar
```

Inside the shell:

```text
shell:> sync <source> <destination> [options]
shell:> help sync
shell:> exit
```

For non-interactive execution, pass a Spring Shell command script and include an
explicit `exit` command:

```bash
cat > /tmp/photo-sync-commands.txt <<'EOF'
sync /path/to/source /path/to/destination --dry-run
exit
EOF

java -Dspring.shell.interactive.enabled=false \
  -jar target/local-photo-sync-1.0.0-SNAPSHOT.jar \
  @/tmp/photo-sync-commands.txt
```

---

## 🛠 Usage

### Basic Command Syntax

```
sync <source> <destination> [options]
```

**Arguments:**
- `source` (required) — Directory containing the media files to organize
- `destination` (required) — Target directory for organized files

### Common Scenarios

Commands below are entered in the interactive Spring Shell.

#### 1. Previewing a Sync (Dry Run)
Without `--execute`, the command previews destinations without copying files. `--dry-run`
explicitly forces preview mode and takes precedence over `--execute`.

```bash
sync /Users/bruno/Pictures/Import /Users/bruno/Pictures/Organized
```

#### 2. Executing the Actual Sync
Add the `--execute` flag to perform real file copies.

```bash
sync /Users/bruno/Pictures/Import /Users/bruno/Pictures/Organized --execute
```

#### 3. Handling Undated Files
If some files have no date in their filename or embedded metadata, specify a folder
to collect them in:

```bash
sync /src /dest --undated-folder "Review_Needed" --execute
```

Alternatively, use `--skip-undated` to ignore files that cannot be dated:

```bash
sync /src /dest --skip-undated --execute
```

#### 4. Valkey State Persistence (Resume Capability)
Enable Valkey state tracking for processed files and session metadata:

```bash
sync /src /dest --execute --use-valkey
```

Resume an existing session instead of overwriting its state:

```bash
sync /src /dest --execute --use-valkey --resume-session
```

`--clear-state` asks the state repository to clear state before starting. In the current
implementation `ValkeyStateService.flushDb()` is a no-op placeholder (tracked by issue #208).

#### 5. Duplicate Detection
Scan the source media for potential visual duplicates after syncing:

```bash
sync /src /dest --find-dupes --dupe-threshold 10
```

A lower threshold reports only closer matches; the default is `10`.

#### 6. Customizing Logs
Change the log level or add a log file for the command:

```bash
sync /src /dest --execute --log-level DEBUG
sync /src /dest --execute --log-file /var/log/photo-sync.log
```

#### 7. Health Report
The `doctor` command checks Valkey connectivity, path permissions, Valkey session
health, and filesystem case sensitivity:

```bash
doctor --source /Users/bruno/Pictures/Import --destination /Users/bruno/Pictures/Organized
```

#### 8. Combined Example
```bash
sync /media/import /media/organized \
  --execute \
  --use-valkey \
  --undated-folder "To_Review" \
  --log-level INFO \
  --log-file sync.log
```

---

### Complete Options Reference

#### `sync`

| Option | Description | Default |
|--------|-------------|---------|
| `<source>` | Source directory containing media files | *(required, positional)* |
| `<destination>` | Destination directory for organized files | *(required, positional)* |
| `--dry-run` | Preview changes without executing; overrides `--execute` | `false` (dry-run is active whenever `--execute` is not set) |
| `--execute` | Perform actual file copy operations | `false` |
| `--undated-folder` | Folder for files without date metadata | `undated` when omitted |
| `--skip-undated` | Skip files without date metadata instead of copying them | `false` |
| `--clear-state` | Reset the Valkey sync state | `false` |
| `--use-valkey` | Enable Valkey state persistence when reachable | `false` |
| `--log-level` | Logging verbosity (`DEBUG`, `INFO`, `WARN`, `ERROR`) | `INFO` |
| `--log-file` | Path to a file for saving logs | `null` (console only) |
| `--resume-session` | Resume existing session instead of creating a new one | `false` |
| `--find-dupes` | Find perceptual-hash duplicates among media files | `false` |
| `--dupe-threshold` | Hamming distance threshold for perceptual hash matching | `10` |

#### `doctor`

| Option | Description | Default |
|--------|-------------|---------|
| `--source` | Source directory to check | none |
| `--destination` | Destination directory to check | none |

**Important constraints:**
- `--resume-session` and `--clear-state` cannot be used together.
- `--use-valkey` requires a reachable Valkey/Redis instance. If the connection check fails, the CLI prints a disconnected status and runs the sync in stateless mode.
- `source` and `destination` are required for `sync`; `source` must be an existing directory and `destination` must resolve to a directory path.
- Dry-run is the default because `--execute` defaults to `false`; files are never copied or modified without `--execute`.

---

## 📂 Destination Structure

Files are organized as:

```
<destination>/
├── <year>/
│   └── <month>/
│       ├── Photos/
│       │   └── [WhatsApp/]
│       └── Videos/
│           └── [WhatsApp/]
└── undated/                    # or custom --undated-folder name
    └── [WhatsApp/]
```

- **Photos** vs **Videos** are separated by media type based on file extension.
- **WhatsApp** photos match the filename pattern `IMG-YYYYMMDD-WA####` and are placed in a `WhatsApp/` subfolder.
- **Undated** files go directly into the `undated` folder (or the name provided with `--undated-folder`) unless `--skip-undated` is set. For undated WhatsApp files, a `WhatsApp/` subfolder is added below the undated folder.

---

## 📚 Documentation

For deep dives into the system, check the `docs/` directory:

- [Architecture](docs/ARCHITECTURE.md) — System design and service responsibilities.
- [CLI Reference](docs/CLI.md) — Detailed command usage and options.
- [Destination Structure](docs/DESTINATION_STRUCTURE.md) — How your files are organized.
- [Testing Guidelines](docs/TESTING.md) — Testing strategy and coverage.
- [Task List](docs/TASKS.md) — Implementation status.
- [Valkey Integration](docs/VALKEY_INTEGRATION.md) — State persistence schema and workflow.

---

## ⚙️ Configuration

Configuration is managed via `src/main/resources/application.yml` or Spring Boot environment
variables:

| Property | Default | Description |
|----------|---------|-------------|
| `valkey.host` | `127.0.0.1` | Valkey/Redis hostname (`VALKEY_HOST`) |
| `valkey.port` | `6379` | Valkey/Redis port (`VALKEY_PORT`) |
| `valkey.user` | *(empty)* | Optional Valkey ACL username |
| `valkey.password` | *(empty)* | Optional Valkey authentication password |
| `valkey.namespace` | `local-photo-sync:` | Prefix used for all state keys |
| `valkey.enabled` | `true` | Set to `false` to select the no-op state repository |
| `sync.threads` | `4` | Number of worker threads used during a sync |
| `sync.photo-folder` | `Photos` | Destination folder name for photos |
| `sync.video-folder` | `Videos` | Destination folder name for videos |
| `sync.whatsapp-folder` | `WhatsApp` | Destination folder name for WhatsApp media |
| `sync.task-timeout-minutes` | `120` | Maximum wait per file task before timing out |

---

## 🔒 Security

- **Path traversal protection**: User-provided source, destination, folder names, and filenames are validated via `PathSanitizer`.
- **No hardcoded secrets**: Valkey credentials are loaded from configuration or environment variables.
- **Session-scoped state**: Processed-file and hash data are stored under namespace-prefixed, per-session keys.

---

## 📄 License

MIT
