# QA Protocol: CLI Regression Suite

## 1. Build and Execute

```bash
mvn clean package -DskipTests
./scripts/cli-regression.sh
```

The script requires Java on `PATH` and a SHA-256 utility (`sha256sum` or `shasum`).
See `QA_BLUEPRINT.md` for the automated test cases and out-of-scope scenarios.

## 2. Pass Criteria

- Script exits `0` and prints `RESULT: PASS 🟢`.
- `regression-reporter.log` contains no `FAIL` entries.
- TC-01 copies exactly the non-empty supported media fixtures with matching SHA-256.
- TC-02 writes no destination files.
- TC-03 skips the undated fixture.
- TC-04 passes when Valkey is available or is explicitly reported as `SKIP` in stateless mode.

## 3. Failure Protocol

If the script exits non-zero or prints `RESULT: FAIL`:

1. Inspect the failing case in `regression.log` and the printed CLI output.
2. Identify whether the failure is in the CLI, fixture data, or environment setup.
3. Fix and rebuild the JAR.
4. Re-run the suite until it is green.
