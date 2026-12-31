# Testing Guidelines

## Testing Categories

### Unit Tests
Individual services tested in isolation with dependencies mocked. Focus on business logic, date extraction, path generation, and error handling.

### Integration Tests
Complete workflow tested end-to-end, verifying that all services work together correctly and that files are organized as expected.

## Coverage Target

**Documented target: 80% line coverage.**

`mvn verify` runs the JaCoCo `check` goal and fails the build when overall line coverage
falls below the ratchet value configured as `coverage.line.minimum` in `pom.xml`. The
ratchet was introduced at **61%** (baseline coverage was 732/1192 lines, 61.4%) and should
be raised as tests are added until it reaches `0.80`. No production classes are excluded
from coverage. Reports are written to `target/site/jacoco/` (`index.html`, `jacoco.csv`,
`jacoco.xml`).

## Quality Gates (CI)

The GitHub Actions workflow in `.github/workflows/ci.yml` runs on pushes and pull requests
targeting `main` with **Java 21** (Temurin). It executes:

```bash
mvn -B clean verify
```

The build fails on test failures and on any of the following quality gates:

- **JaCoCo**: overall line coverage must meet `coverage.line.minimum` (`0.61` initially,
  target `0.80`).
- **SpotBugs**: `failOnError=true`; existing findings are narrowly suppressed by class and
  bug pattern in `config/spotbugs-exclude.xml`. New findings in other classes or bug
  patterns fail the build. Remove suppressions as the underlying code is fixed.
- **Checkstyle**: `failOnViolation=true` using the focused ruleset in
  `config/checkstyle/checkstyle.xml` (imports, empty blocks, equality/hash code, boolean
  logic, switch/default, modifiers, and obvious style errors).
- **PMD**: `failOnViolation=true` using the Maven PMD plugin's default ruleset.

The workflow uploads JaCoCo, SpotBugs, Checkstyle, and PMD reports as build artifacts even
when the build fails. Run the same gates locally with `mvn clean verify`; individual checks
can be run with `mvn spotbugs:check`, `mvn checkstyle:check`, and `mvn pmd:check`.

## Test Scenarios

### Date Extraction
- All supported filename date formats
- Edge cases (malformed dates, missing components)
- WhatsApp file detection
- Media type detection (Photo vs Video)

### EXIF Handling
- Reading EXIF dates from images
- Updating EXIF dates for harmonization
- Adding EXIF to images without metadata
- Handling files without EXIF gracefully

### File Operations
- Correct destination path generation based on date
- Duplicate file handling (skip silently)
- Folder structure creation as needed
- File attribute preservation

### File Discovery
- Finding media files in directories
- Filtering by supported extensions
- Recursive directory scanning
- Handling empty directories

### Workflow Orchestration
- Full synchronization process
- Date resolution priority
- EXIF harmonization
- Statistics collection and reporting

## Test Data

### Images
- Multiple filename date format variations
- Files with matching EXIF and filename dates
- Files with mismatched EXIF dates (for harmonization testing)
- Files without any EXIF metadata

### Videos
- Video files with dates in filename
- WhatsApp video files

### Edge Cases
- Files without parseable dates
- Duplicate filenames
- Files in nested directories
- Special characters in filenames

## Best Practices

1. **Independent tests**: Each test runs independently without depending on other tests
2. **Descriptive names**: Test names clearly describe what is being verified
3. **Single responsibility**: One assertion focus per test for clear failure diagnosis
4. **Arrange-Act-Assert**: Follow the AAA pattern consistently
5. **Edge cases**: Test boundary conditions, empty values, and null inputs
6. **Performance**: Keep unit tests fast by avoiding slow operations
7. **Mock external dependencies**: Isolate units from file system and other services

## Test Data Approach

For file operations, use temporary directories that are automatically cleaned up after tests. This allows testing actual file operations without polluting the file system.
