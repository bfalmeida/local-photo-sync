package com.github.bfalmeida.photosync.service;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.mp4.Mp4MetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.mp4.media.Mp4MediaDirectory;
import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.MediaType;
import org.apache.commons.imaging.Imaging;
import org.apache.commons.imaging.common.ImageMetadata;
import org.apache.commons.imaging.formats.jpeg.JpegImageMetadata;
import org.apache.commons.imaging.formats.jpeg.exif.ExifRewriter;
import org.apache.commons.imaging.formats.tiff.TiffImageMetadata;
import org.apache.commons.imaging.formats.tiff.constants.ExifTagConstants;
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputDirectory;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Objects;
import java.util.Optional;

@Component
public class ExifMetadataService {
    private static final Logger LOG = LoggerFactory.getLogger(ExifMetadataService.class);

    private static final String[] IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png"};
    private static final String[] VIDEO_EXTENSIONS = {".mp4", ".mov"};

    private final FilenameDateExtractor filenameDateExtractor;

    public ExifMetadataService(FilenameDateExtractor filenameDateExtractor) {
        this.filenameDateExtractor = Objects.requireNonNull(
                filenameDateExtractor, "filenameDateExtractor must not be null");
    }

    public Optional<LocalDateTime> readExifDate(MediaFile mediaFile) {
        try {
            File file = mediaFile.path().toFile();
            if (!file.exists() || !file.canRead()) {
                return Optional.empty();
            }

            if (isImage(mediaFile)) {
                return readImageExifDate(file);
            } else if (isVideo(mediaFile)) {
                return readVideoCreationDate(file);
            }
            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public Optional<LocalDateTime> harmonizeDate(MediaFile mediaFile) {
        try {
            File file = mediaFile.path().toFile();
            if (!file.exists() || !file.canRead()) {
                return Optional.empty();
            }

            Optional<FilenameDateExtractor.DateInfo> filenameDate =
                    filenameDateExtractor.extract(mediaFile.fileName());

            if (filenameDate.isEmpty()) {
                return Optional.empty();
            }

            LocalDateTime correctedDate = LocalDateTime.of(
                    filenameDate.get().year(), filenameDate.get().month(), 1, 0, 0, 0);
            Optional<LocalDateTime> exifDate = readExifDate(mediaFile);

            if (exifDate.isPresent() && datesMatchYearMonth(exifDate.get(), filenameDate.get())) {
                return Optional.empty();
            }

            if (!isJpeg(mediaFile)) {
                return Optional.empty();
            }

            return writeExifDate(mediaFile, correctedDate)
                    ? Optional.of(correctedDate)
                    : Optional.empty();
        } catch (Exception e) {
            LOG.warn("Failed to harmonize EXIF date for {}: {}", mediaFile.fileName(), e.getMessage());
            return Optional.empty();
        }
    }

    private boolean writeExifDate(MediaFile mediaFile, LocalDateTime date) {
        File file = mediaFile.path().toFile();
        Path sourcePath = file.toPath();
        Path tempPath = null;
        try {
            Path parentDir = sourcePath.getParent();
            if (parentDir == null) {
                parentDir = Paths.get("").toAbsolutePath();
            }
            tempPath = Files.createTempFile(parentDir, "exif_update_", ".jpg");

            TiffOutputSet outputSet = null;
            final ImageMetadata metadata = Imaging.getMetadata(file);
            if (metadata instanceof JpegImageMetadata jpegMetadata) {
                TiffImageMetadata tiffMetadata = jpegMetadata.getExif();
                if (tiffMetadata != null) {
                    outputSet = tiffMetadata.getOutputSet();
                }
            }
            if (outputSet == null) {
                outputSet = new TiffOutputSet();
            }

            String dateString = date.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"));
            TiffOutputDirectory rootDirectory = outputSet.getOrCreateRootDirectory();
            rootDirectory.removeField(TiffTagConstants.TIFF_TAG_DATE_TIME);
            rootDirectory.add(TiffTagConstants.TIFF_TAG_DATE_TIME, dateString);

            TiffOutputDirectory exifDirectory = outputSet.getOrCreateExifDirectory();
            exifDirectory.removeField(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL);
            exifDirectory.add(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL, dateString);

            try (FileOutputStream fos = new FileOutputStream(tempPath.toFile())) {
                new ExifRewriter().updateExifMetadataLossless(file, fos, outputSet);
            }

            try {
                Files.move(tempPath, sourcePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                LOG.info("Successfully wrote EXIF date {} to {}", dateString, file.getName());
            } catch (IOException atomicUnsupported) {
                Files.move(tempPath, sourcePath, StandardCopyOption.REPLACE_EXISTING);
                LOG.info("Successfully wrote EXIF date {} to {} (non-atomic fallback)", dateString, file.getName());
            }
            return true;
        } catch (Exception e) {
            LOG.error("Failed to write EXIF date for {}: {}", mediaFile.fileName(), e.getMessage());
            return false;
        } finally {
            if (tempPath != null) {
                try {
                    Files.deleteIfExists(tempPath);
                } catch (IOException cleanupError) {
                    LOG.warn("Failed to clean up temp file {}: {}", tempPath, cleanupError.getMessage());
                }
            }
        }
    }

    private boolean isJpeg(MediaFile mediaFile) {
        String lowerName = mediaFile.fileName().toLowerCase();
        return lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg");
    }

    private Optional<LocalDateTime> readImageExifDate(File file) {
        try {
            Metadata metadata = ImageMetadataReader.readMetadata(file);

            ExifSubIFDDirectory exifDir = metadata.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
            if (exifDir != null && exifDir.containsTag(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL)) {
                Date date = exifDir.getDate(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL);
                if (date != null) {
                    return Optional.of(LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault()));
                }
            }

            ExifIFD0Directory exifIfd0Dir = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
            if (exifIfd0Dir != null && exifIfd0Dir.containsTag(ExifIFD0Directory.TAG_DATETIME)) {
                Date date = exifIfd0Dir.getDate(ExifIFD0Directory.TAG_DATETIME);
                if (date != null) {
                    return Optional.of(LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault()));
                }
            }

            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private Optional<LocalDateTime> readVideoCreationDate(File file) {
        try {
            Metadata metadata = Mp4MetadataReader.readMetadata(file);

            for (Directory directory : metadata.getDirectories()) {
                // Check MP4 media directory for creation time tag
                if (directory instanceof Mp4MediaDirectory) {
                    Date date = directory.getDate(Mp4MediaDirectory.TAG_CREATION_TIME);
                    if (date != null) {
                        return Optional.of(LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault()));
                    }
                }
            }

            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private boolean isImage(MediaFile mediaFile) {
        String lowerName = mediaFile.fileName().toLowerCase();
        for (String ext : IMAGE_EXTENSIONS) {
            if (lowerName.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private boolean isVideo(MediaFile mediaFile) {
        String lowerName = mediaFile.fileName().toLowerCase();
        for (String ext : VIDEO_EXTENSIONS) {
            if (lowerName.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private boolean datesMatchYearMonth(LocalDateTime exifDate, FilenameDateExtractor.DateInfo filenameDate) {
        return exifDate.getYear() == filenameDate.year() && 
               exifDate.getMonthValue() == filenameDate.month();
    }
}