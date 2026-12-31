#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DATASET_ROOT="$PROJECT_ROOT/test-dataset"
LOG_FILE="$PROJECT_ROOT/regression.log"
REPORT_FILE="$PROJECT_ROOT/regression-reporter.log"

JAR_FILE="$(find "$PROJECT_ROOT/target" -maxdepth 1 -type f -name 'local-photo-sync-*.jar' ! -name '*.original' | sort | head -n 1)"
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/photo-sync-regression.XXXXXX")"
SRC_DIR="$WORK_DIR/source"
DEST_DIR="$WORK_DIR/destination"
UNDATED_FOLDER="undated"

cleanup() {
    rm -rf "$WORK_DIR"
}
trap cleanup EXIT

: > "$LOG_FILE"
: > "$REPORT_FILE"
LAST_OUTPUT=""
LAST_DURATION="0.000"

if [ -z "$JAR_FILE" ]; then
    echo "ERROR: No executable JAR found under $PROJECT_ROOT/target. Run 'mvn package -DskipTests' first." >&2
    exit 1
fi
if [ ! -d "$DATASET_ROOT/source" ]; then
    echo "ERROR: Dataset source directory not found: $DATASET_ROOT/source" >&2
    exit 1
fi

echo "---------------------------------------------------"
echo "🛡️  PHOTO-SYNC REGRESSION SUITE"
echo "---------------------------------------------------"
echo "📍 PROJECT ROOT: $PROJECT_ROOT"
echo "📦 JAR:          $JAR_FILE"
echo "🧪 WORK DIR:     $WORK_DIR"
echo "---------------------------------------------------"

mkdir -p "$SRC_DIR"
cp -R "$DATASET_ROOT/source/." "$SRC_DIR/"

SOURCE_COUNT="$(
    find "$SRC_DIR" -type f -size +0c \
        \( -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.png' -o -iname '*.gif' -o -iname '*.bmp' -o -iname '*.heic' -o -iname '*.heif' \
        -o -iname '*.mp4' -o -iname '*.mov' -o -iname '*.avi' -o -iname '*.mkv' -o -iname '*.wmv' \) \
        | wc -l | tr -d ' '
)"
if [ "$SOURCE_COUNT" -eq 0 ]; then
    echo "ERROR: No non-empty supported media fixtures found in $DATASET_ROOT/source" >&2
    exit 1
fi
echo "📂 Source media fixtures: $SOURCE_COUNT"
echo "---------------------------------------------------"

now_ns() {
    if command -v python3 >/dev/null 2>&1; then
        python3 -c 'import time; print(time.time_ns())'
    elif command -v perl >/dev/null 2>&1; then
        perl -MTime::HiRes=time -e 'printf "%.0f\n", time() * 1000000000'
    else
        echo $(( $(date +%s) * 1000000000 ))
    fi
}

duration_seconds() {
    local start="$1"
    local end="$2"
    awk -v start="$start" -v end="$end" 'BEGIN { printf "%.3f", (end - start) / 1000000000 }'
}

sha256_of() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | awk '{print $1}'
    else
        echo "ERROR: Neither sha256sum nor shasum is available" >&2
        return 1
    fi
}

record_result() {
    local line="$1"
    echo "$line" | tee -a "$REPORT_FILE" >> "$LOG_FILE"
}

fail_case() {
    local id="$1"
    local message="$2"
    local start="${3:-$(now_ns)}"
    local duration
    duration="$(duration_seconds "$start" "$(now_ns)")"
    record_result "[TEST] $id | FAIL | Duration: ${duration}s"
    echo "  ❌ FAIL: $message" >&2
    if [ -n "$LAST_OUTPUT" ] && [ -f "$LAST_OUTPUT" ]; then
        echo "--- Last CLI output ---" >&2
        tail -n 40 "$LAST_OUTPUT" >&2
    fi
    exit 1
}

pass_case() {
    local id="$1"
    local message="$2"
    record_result "[TEST] $id | PASS | Duration: ${LAST_DURATION}s"
    echo "  ✅ PASS: $message"
}

skip_case() {
    local id="$1"
    local message="$2"
    record_result "[TEST] $id | SKIP | Duration: ${LAST_DURATION}s"
    echo "  ⚠️  SKIP: $message"
}

reset_dest() {
    rm -rf "$DEST_DIR"
    mkdir -p "$DEST_DIR"
}

run_sync() {
    local id="$1"
    shift
    local cmd_file="$WORK_DIR/${id}.cmd"
    local output_file="$WORK_DIR/${id}.out"
    local arg escaped

    {
        printf 'sync'
        for arg in "$@"; do
            case "$arg" in
                -*) printf ' %s' "$arg" ;;
                *)
                    escaped="${arg//\\/\\\\}"
                    escaped="${escaped//\"/\\\"}"
                    printf ' "%s"' "$escaped"
                    ;;
            esac
        done
        printf '\nexit\n'
    } > "$cmd_file"

    local start end status
    start="$(now_ns)"
    set +e
    java -Dspring.shell.interactive.enabled=false -jar "$JAR_FILE" "@$cmd_file" > "$output_file" 2>&1
    status=$?
    set -e
    end="$(now_ns)"
    LAST_OUTPUT="$output_file"
    LAST_DURATION="$(duration_seconds "$start" "$end")"
    cat "$output_file" >> "$LOG_FILE"

    if [ "$status" -ne 0 ]; then
        fail_case "$id" "CLI process exited with status $status" "$start"
    fi
    if grep -q '^Error:' "$output_file" || grep -q '\[FATAL\]' "$output_file"; then
        fail_case "$id" "CLI reported an error" "$start"
    fi
}

count_dest_files() {
    find "$DEST_DIR" -type f | wc -l | tr -d ' '
}

verify_dest_checksums() {
    local id="$1"
    local start="$2"
    local checked=0
    local dest_file base src_file expected actual

    while IFS= read -r -d '' dest_file; do
        base="$(basename "$dest_file")"
        src_file="$(find "$SRC_DIR" -type f -name "$base" | head -n 1)"
        if [ -z "$src_file" ]; then
            fail_case "$id" "Destination file has no matching source fixture: $dest_file" "$start"
        fi
        expected="$(sha256_of "$src_file")"
        actual="$(sha256_of "$dest_file")"
        if [ "$expected" != "$actual" ]; then
            fail_case "$id" "Checksum mismatch for $base: expected $expected, got $actual" "$start"
        fi
        checked=$((checked + 1))
    done < <(find "$DEST_DIR" -type f -print0)
    echo "$checked"
}

# --- TEST CASE 01: STANDARD SYNC ---
echo "[TC-01] Standard Sync..."
START_TC01="$(now_ns)"
reset_dest
run_sync "TC-01" "$SRC_DIR" "$DEST_DIR" --execute --undated-folder "$UNDATED_FOLDER"
DEST_COUNT="$(count_dest_files)"
if [ "$DEST_COUNT" -ne "$SOURCE_COUNT" ]; then
    fail_case "TC-01" "Expected $SOURCE_COUNT destination files, found $DEST_COUNT" "$START_TC01"
fi
if ! grep -q "Found ${SOURCE_COUNT} files: ${SOURCE_COUNT} copied, 0 skipped, 0 errors" "$LAST_OUTPUT"; then
    fail_case "TC-01" "Unexpected sync statistics output" "$START_TC01"
fi
CHECKED_COUNT="$(verify_dest_checksums "TC-01" "$START_TC01")"
if [ "$CHECKED_COUNT" -ne "$SOURCE_COUNT" ]; then
    fail_case "TC-01" "Checksum verification checked $CHECKED_COUNT files, expected $SOURCE_COUNT" "$START_TC01"
fi
LAST_DURATION="$(duration_seconds "$START_TC01" "$(now_ns)")"
pass_case "TC-01" "Copied $SOURCE_COUNT files with matching SHA-256 checksums."

# --- TEST CASE 02: DRY RUN ---
echo "[TC-02] Dry Run (Verify no-op)..."
START_TC02="$(now_ns)"
reset_dest
run_sync "TC-02" "$SRC_DIR" "$DEST_DIR" --dry-run --undated-folder "$UNDATED_FOLDER"
FILE_COUNT="$(count_dest_files)"
if [ "$FILE_COUNT" -ne 0 ]; then
    fail_case "TC-02" "Dry-run wrote $FILE_COUNT file(s) to destination" "$START_TC02"
fi
if ! grep -q "Found ${SOURCE_COUNT} files: ${SOURCE_COUNT} copied, 0 skipped, 0 errors" "$LAST_OUTPUT"; then
    fail_case "TC-02" "Dry-run did not report expected preview counts" "$START_TC02"
fi
LAST_DURATION="$(duration_seconds "$START_TC02" "$(now_ns)")"
pass_case "TC-02" "No files copied during dry-run."

# --- TEST CASE 03: SKIP UNDATED ---
echo "[TC-03] Skip Undated..."
START_TC03="$(now_ns)"
reset_dest
if [ ! -s "$SRC_DIR/totally_undated.jpg" ]; then
    fail_case "TC-03" "Expected non-empty totally_undated.jpg fixture in dataset" "$START_TC03"
fi
run_sync "TC-03" "$SRC_DIR" "$DEST_DIR" --execute --skip-undated --undated-folder "$UNDATED_FOLDER"
if find "$DEST_DIR" -type f -name 'totally_undated.jpg' | grep -q .; then
    fail_case "TC-03" "Undated file was copied despite --skip-undated" "$START_TC03"
fi
if ! grep -Eq "Found ${SOURCE_COUNT} files: [0-9]+ copied, [1-9][0-9]* skipped, 0 errors" "$LAST_OUTPUT"; then
    fail_case "TC-03" "Skip-undated did not report skipped files" "$START_TC03"
fi
if [ "$(count_dest_files)" -gt 0 ]; then
    CHECKED_COUNT="$(verify_dest_checksums "TC-03" "$START_TC03")"
    if [ "$CHECKED_COUNT" -ne "$(count_dest_files)" ]; then
        fail_case "TC-03" "Copied dated files failed checksum verification" "$START_TC03"
    fi
fi
LAST_DURATION="$(duration_seconds "$START_TC03" "$(now_ns)")"
pass_case "TC-03" "Undated fixture skipped and any dated copies verified."

# --- TEST CASE 04: STATE PERSISTENCE / CLEAR STATE (Valkey-dependent) ---
echo "[TC-04] Clear State / Valkey Persistence..."
START_TC04="$(now_ns)"
reset_dest
run_sync "TC-04" "$SRC_DIR" "$DEST_DIR" --execute --use-valkey --clear-state --undated-folder "$UNDATED_FOLDER"
if grep -q "VALKEY STATUS: Connected" "$LAST_OUTPUT"; then
    if [ "$(count_dest_files)" -ne "$SOURCE_COUNT" ]; then
        fail_case "TC-04" "Initial stateful pass did not copy all source files" "$START_TC04"
    fi
    CHECKED_COUNT="$(verify_dest_checksums "TC-04" "$START_TC04")"
    if [ "$CHECKED_COUNT" -ne "$SOURCE_COUNT" ]; then
        fail_case "TC-04" "Initial stateful copy checksum verification failed" "$START_TC04"
    fi
    run_sync "TC-04" "$SRC_DIR" "$DEST_DIR" --execute --use-valkey --undated-folder "$UNDATED_FOLDER"
    if ! grep -q "Found ${SOURCE_COUNT} files: 0 copied, ${SOURCE_COUNT} skipped, 0 errors" "$LAST_OUTPUT"; then
        fail_case "TC-04" "Second stateful pass unexpectedly copied files" "$START_TC04"
    fi
    if [ "$(count_dest_files)" -ne "$SOURCE_COUNT" ]; then
        fail_case "TC-04" "Destination file count changed during stateful no-op pass" "$START_TC04"
    fi
    reset_dest
    run_sync "TC-04" "$SRC_DIR" "$DEST_DIR" --execute --use-valkey --clear-state --undated-folder "$UNDATED_FOLDER"
    if [ "$(count_dest_files)" -ne "$SOURCE_COUNT" ]; then
        fail_case "TC-04" "--clear-state did not allow files to be copied again" "$START_TC04"
    fi
    LAST_DURATION="$(duration_seconds "$START_TC04" "$(now_ns)")"
    pass_case "TC-04" "State persisted across runs and --clear-state forced a fresh copy."
else
    LAST_DURATION="$(duration_seconds "$START_TC04" "$(now_ns)")"
    skip_case "TC-04" "Valkey is not reachable; CLI fell back to stateless mode."
fi

echo "---------------------------------------------------"
echo "RESULT: PASS 🟢"
echo "---------------------------------------------------"
