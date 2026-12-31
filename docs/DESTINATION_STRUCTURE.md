# Destination Structure

## Folder Hierarchy

Files with a date are organized in a year/month hierarchy with separate folders for
photos and videos:

```
<destination>/
└── YYYY/                    # Year folders (4-digit)
    └── MM/                  # Month folders (2-digit)
        ├── Photos/
        │   ├── [media files]
        │   └── WhatsApp/
        │       └── [WhatsApp media files]
        └── Videos/
            ├── [media files]
            └── WhatsApp/
                └── [WhatsApp media files]
```

Files with no date are placed directly in the configured undated folder (default
`undated`), without `Photos/` or `Videos/` subfolders:

```
<destination>/
└── undated/                 # or custom --undated-folder name
    ├── [undated media files]
    └── WhatsApp/            # only for undated WhatsApp files
        └── [undated WhatsApp media files]
```

## Media Types

### Photos
Supported photo extensions (`jpg`, `jpeg`, `png`, `gif`, `bmp`, `heic`, `heif`) are placed
in the configured photo folder (`Photos` by default).

### Videos
Supported video extensions (`mp4`, `mov`, `avi`, `mkv`, `wmv`) are placed in the
configured video folder (`Videos` by default).

## WhatsApp Detection

Files matching the filename pattern `IMG-YYYYMMDD-WA####` are marked as WhatsApp media.
They are placed in a `WhatsApp/` subfolder within the dated photo/video folder or within
the undated folder.

## Date Extraction

Dates are resolved in this priority order:

1. **Filename date**: extracted from supported filename patterns.
2. **Embedded metadata**: EXIF date for images or MP4/MOV creation date.
3. **Filesystem creation timestamp**: used when no filename or embedded date is available
   and `--skip-undated` is not set.

The folder structure (`YYYY/MM`) is determined from the extracted year and month.

## Special Cases

### Duplicates
- If a destination file already exists, `FileCopyService` returns `SKIPPED` and leaves the
  existing file untouched.
- In Valkey sessions, a file whose content hash matches an already processed hash in the
  same session is skipped and marked with reason `Duplicate`.

### Undated Files
Files without an extractable date are either:
- Copied to the configured undated folder (`--undated-folder`), or
- Skipped when `--skip-undated` is set.

### Folder Creation
Folders are created only when needed:
- Year/month folders are created when files exist for that date.
- `Photos/` or `Videos/` folders are created for dated files.
- `WhatsApp/` is created only when applicable.
- The undated folder is created only when an undated file is copied.
