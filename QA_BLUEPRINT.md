# QA Blueprint: CLI Regression Suite

**Project:** `local-photo-sync`  
**Target:** `scripts/cli-regression.sh`

## 1. Purpose

The regression script verifies the end-to-end CLI against the packaged executable JAR
using an isolated temporary copy of `test-dataset/source`. It never writes generated
files into tracked directories and always cleans up its temporary workspace.

## 2. Automated Coverage

| ID | Scenario | Assertions |
| :--- | :--- | :--- |
| **TC-01** | Standard sync (`--execute`) | Exact source/destination file count, CLI summary counts, SHA-256 match for every copied file |
| **TC-02** | Dry run (`--dry-run`) | Destination remains empty, CLI preview counts match source count |
| **TC-03** | Skip undated (`--skip-undated`) | Undated fixture is not copied, skipped count is positive, any dated copies match SHA-256 |
| **TC-04** | Valkey state and `--clear-state` | Runs only when Valkey is reachable; verifies second pass skips all files and `--clear-state` allows a fresh copy. Clearly reported as `SKIP` in stateless mode |

Each case records a duration in `regression.log` and `regression-reporter.log` in the
format `[TEST] <ID> | <PASS|FAIL|SKIP> | Duration: <X.XXX>s`.

## 3. Execution and Failure Handling

- Resolve the script and project root portably (`dirname`/`cd`, no `readlink -f` requirement).
- Invoke the CLI through a Spring Shell command script with
  `-Dspring.shell.interactive.enabled=false` and an explicit `exit` command.
- Treat non-zero JVM exits, `Error:` responses, and `[FATAL]` output as regressions.
- Exit non-zero immediately on any failed assertion; print recent CLI output for diagnosis.

## 4. Out of Scope (Not Automated Here)

The previous blueprint proposed disk-full, network-outage, kill-9 recovery, deep-path,
concurrent-sync, and read-only-source scenarios (TC-12..TC-18). Those require privileged
or external environment setup and are not implemented by this script. They should be
tracked and validated separately rather than claimed as automated coverage.

## 5. Certification

A run is green only when the script prints `RESULT: PASS 🟢`, exits `0`, all executed
cases pass, and any skipped case is explicitly marked `SKIP` (currently only TC-04 when
no Valkey instance is available).
