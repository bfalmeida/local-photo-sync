# Media Test Fixtures

All files in this directory are small, synthetically generated fixtures created by
`scripts/GenerateTestFixtures.java` (no third-party media, no licensing constraints).

| File | Description |
|------|-------------|
| `test_image.jpg` | Valid 32x24 JPEG with IFD0 `DateTime` and EXIF `DateTimeOriginal` set to `2021:06:15 10:30:00` |
| `test_image_no_exif.jpg` | Valid JPEG without EXIF metadata |
| `test_image.png` | Valid PNG image |
| `test_video.mp4` | Minimal MP4 container with `mvhd` creation time `2022-03-20 12:00:00 UTC` |
| `test_video.mov` | Minimal QuickTime container with the same creation time |
| `corrupt_image.jpg` | Truncated/corrupt JPEG header |
| `IMG-20230301-WA0001.jpg` | WhatsApp-named JPEG variant |
| `IMG-20230301-WA0002.mp4` | WhatsApp-named MP4 variant |

The same fixtures (with dataset filenames) populate `test-dataset/source/` so CLI
regression tests exercise real metadata extraction and file copying.
