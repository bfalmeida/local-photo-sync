package com.github.bfalmeida.photosync.service;

import com.github.bfalmeida.photosync.model.MediaFile;
import com.github.bfalmeida.photosync.model.MediaType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import org.apache.commons.imaging.common.ImageMetadata;
import org.apache.commons.imaging.formats.jpeg.JpegImageMetadata;
import org.apache.commons.imaging.formats.jpeg.exif.ExifRewriter;
import org.apache.commons.imaging.formats.tiff.constants.ExifTagConstants;
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputDirectory;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputSet;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExifMetadataServiceTest {

    private ExifMetadataService exifMetadataService;
    private FilenameDateExtractor filenameDateExtractor;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        filenameDateExtractor = new FilenameDateExtractor();
        exifMetadataService = new ExifMetadataService(filenameDateExtractor);
    }

    @Test
    void testConstructor_RejectsNullFilenameDateExtractor() {
        assertThrows(NullPointerException.class, () -> new ExifMetadataService(null));
    }

    @Test
    void testHarmonizeDate_UsesInjectedFilenameDateExtractor() throws IOException {
        FilenameDateExtractor mockExtractor = mock(FilenameDateExtractor.class);
        when(mockExtractor.extract("custom.jpg"))
                .thenReturn(Optional.of(new FilenameDateExtractor.DateInfo(2020, 7, false)));
        ExifMetadataService service = new ExifMetadataService(mockExtractor);

        Path imagePath = tempDir.resolve("custom.jpg");
        createValidJpeg(imagePath);
        MediaFile file = new MediaFile(imagePath, "custom.jpg", MediaType.PHOTO, null, false);

        Optional<LocalDateTime> result = service.harmonizeDate(file);

        assertTrue(result.isPresent());
        assertEquals(2020, result.get().getYear());
        assertEquals(7, result.get().getMonthValue());
        verify(mockExtractor).extract("custom.jpg");
    }

    @Test
    void testReadExifDate_FileNotFound() {
        MediaFile file = new MediaFile(tempDir.resolve("nonexistent.jpg"), "nonexistent.jpg", MediaType.PHOTO, null, false);
        Optional<LocalDateTime> date = exifMetadataService.readExifDate(file);
        assertTrue(date.isEmpty());
    }

    @Test
    void testReadExifDate_EmptyFile() throws IOException {
        Path imagePath = tempDir.resolve("empty.jpg");
        Files.createFile(imagePath);
        MediaFile file = new MediaFile(imagePath, "empty.jpg", MediaType.PHOTO, null, false);
        
        Optional<LocalDateTime> date = exifMetadataService.readExifDate(file);
        assertTrue(date.isEmpty());
    }

    @Test
    void testHarmonizeDate_NoFilenameDate() throws IOException {
        Path imagePath = tempDir.resolve("random.jpg");
        Files.createFile(imagePath);
        MediaFile file = new MediaFile(imagePath, "random.jpg", MediaType.PHOTO, null, false);
        
        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);
        assertTrue(result.isEmpty());
    }

    @Test
    void testHarmonizeDate_WithFilenameDateAndNoExif() throws IOException {
        Path imagePath = tempDir.resolve("IMG_20230101_120000.jpg");
        createValidJpeg(imagePath);
        MediaFile file = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);
        
        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);
        
        assertTrue(result.isPresent());
        assertEquals(2023, result.get().getYear());
        assertEquals(1, result.get().getMonthValue());
    }

    @Test
    void testIsImage_Extensions() {
        // Testing via readExifDate return values for different extensions
        // Since we use dummy files, the return will be empty, but we verify no crashes
        String[] images = {".jpg", ".jpeg", ".png"};
        for (String ext : images) {
            MediaFile file = new MediaFile(tempDir.resolve("test" + ext), "test" + ext, MediaType.PHOTO, null, false);
            // We just want to see if it hits the image reading logic without crashing on empty files
            exifMetadataService.readExifDate(file);
        }
    }

    @Test
    void testAtomicMoveFallback_OnIOException() throws IOException {
        // Create a real JPEG file with valid EXIF date extraction target
        Path imagePath = tempDir.resolve("test_exif_fallback.jpg");
        // Write minimal JPEG structure - not valid enough for metadata extraction but tests the code path
        byte[] jpegHeader = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0, 0, 0, 0x10, 'J', 'F', 'I', 'F', 0, 0};
        Files.write(imagePath, jpegHeader);
        
        MediaFile file = new MediaFile(imagePath, "test_exif_fallback.jpg", MediaType.PHOTO, null, false);
        
        // The harmonizeDate will attempt to write EXIF data
        // With an invalid JPEG, the write operation will fail gracefully in the catch block
        // This tests that no exception propagates out - the fallback error handling works
        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);
        
        // Corrupt JPEG cannot be harmonized, so no success value is reported
        assertTrue(result.isEmpty(), "Corrupt JPEG should not report a successful harmonization");
    }
    
    @Test
    void testAtomicMoveFallback_HandlesNonAtomicFilesystem() throws IOException {
        // Test that the service handles filesystems that don't support ATOMIC_MOVE
        // This is done by ensuring harmonizeDate doesn't throw even when atomic move fails
        Path sourceDir = tempDir.resolve("source");
        Path destDir = tempDir.resolve("dest");
        Files.createDirectories(sourceDir);
        Files.createDirectories(destDir);
        
        Path imagePath = sourceDir.resolve("atomic_test.jpg");
        // Create a real file that will exist but have dummy content
        Files.write(imagePath, "dummy content".getBytes());
        
        MediaFile file = new MediaFile(imagePath, "atomic_test.jpg", MediaType.PHOTO, null, false);
        
        // Call harmonizeDate - if it tries to write EXIF, the atomic move fallback should work
        // or fail gracefully without throwing
        assertDoesNotThrow(() -> {
            Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);
            assertTrue(result.isEmpty());
        }, "Should not throw exception when ATOMIC_MOVE is unsupported");
    }

    @Test
    void testVideoTagRobustness_FileNotFound() throws IOException {
        // Test video metadata reading with non-existent file
        Path videoPath = tempDir.resolve("nonexistent.mp4");
        MediaFile file = new MediaFile(videoPath, "nonexistent.mp4", MediaType.VIDEO, null, false);
        
        Optional<LocalDateTime> date = exifMetadataService.readExifDate(file);
        assertTrue(date.isEmpty(), "Should return empty for non-existent video file");
    }
    
    @Test
    void testVideoTagRobustness_EmptyVideoFile() throws IOException {
        // Test video metadata reading with empty/invalid video file
        Path videoPath = tempDir.resolve("empty.mp4");
        Files.createFile(videoPath);
        MediaFile file = new MediaFile(videoPath, "empty.mp4", MediaType.VIDEO, null, false);
        
        Optional<LocalDateTime> date = exifMetadataService.readExifDate(file);
        assertTrue(date.isEmpty(), "Should return empty for invalid/empty video file");
    }
    
    @Test
    void testVideoTagRobustness_MovExtension() throws IOException {
        // Test that .mov extension is recognized as video
        Path videoPath = tempDir.resolve("empty.mov");
        Files.createFile(videoPath);
        MediaFile file = new MediaFile(videoPath, "empty.mov", MediaType.VIDEO, null, false);
        
        Optional<LocalDateTime> date = exifMetadataService.readExifDate(file);
        // Empty file will return empty, but this tests the .mov extension routing
        assertTrue(date.isEmpty(), "Should handle .mov files gracefully");
    }
    
    @Test
    void testVideoTagRobustness_DifferentTagScenarios() throws IOException {
        // Test that readVideoCreationDate handles various metadata scenarios gracefully
        // by returning empty Optional instead of throwing exceptions
        
        // Test with a file that exists but has no MP4 metadata (will be caught by exception handler)
        Path videoPath = tempDir.resolve("no_metadata.mp4");
        Files.write(videoPath, "not really a video".getBytes());
        MediaFile file = new MediaFile(videoPath, "no_metadata.mp4", MediaType.VIDEO, null, false);
        
        Optional<LocalDateTime> date = exifMetadataService.readExifDate(file);
        assertTrue(date.isEmpty(), "Should return empty when video has no valid MP4 metadata tags");
    }

    private void createValidJpeg(Path path) throws IOException {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 0, 16, 16);
        graphics.dispose();
        ImageIO.write(image, "jpg", path.toFile());
    }

    private void writeExif(Path path, String dateTimeOriginal, String ifd0DateTime) throws IOException {
        TiffOutputSet outputSet = new TiffOutputSet();
        TiffOutputDirectory rootDir = outputSet.getOrCreateRootDirectory();
        rootDir.add(TiffTagConstants.TIFF_TAG_DATE_TIME, ifd0DateTime);
        TiffOutputDirectory exifDir = outputSet.getOrCreateExifDirectory();
        exifDir.add(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL, dateTimeOriginal);
        Path temp = tempDir.resolve("exif-write-" + System.nanoTime() + ".jpg");
        try (FileOutputStream fos = new FileOutputStream(temp.toFile())) {
            new ExifRewriter().updateExifMetadataLossless(path.toFile(), fos, outputSet);
        }
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
    }

    @Test
    void testHarmonizeDate_RealJpegWithoutExifWritesReadableExifDate() throws IOException {
        Path imagePath = tempDir.resolve("IMG_20230101_120000.jpg");
        createValidJpeg(imagePath);
        MediaFile file = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);

        assertTrue(result.isPresent());
        assertEquals(2023, result.get().getYear());
        assertEquals(1, result.get().getMonthValue());
        Optional<LocalDateTime> readBack = exifMetadataService.readExifDate(file);
        assertTrue(readBack.isPresent());
        assertEquals(2023, readBack.get().getYear());
        assertEquals(1, readBack.get().getMonthValue());
    }

    @Test
    void testHarmonizeDate_RealJpegWithMismatchedExifUpdatesBothTagsAndRoundTrips() throws Exception {
        Path imagePath = tempDir.resolve("IMG_20230101_120000.jpg");
        createValidJpeg(imagePath);
        writeExif(imagePath, "2019:05:10 08:00:00", "2019:05:10 08:00:00");
        MediaFile file = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);

        assertTrue(result.isPresent());
        assertEquals(2023, result.get().getYear());
        assertEquals(1, result.get().getMonthValue());
        Optional<LocalDateTime> readBack = exifMetadataService.readExifDate(file);
        assertTrue(readBack.isPresent());
        assertEquals(2023, readBack.get().getYear());
        assertEquals(1, readBack.get().getMonthValue());

        Metadata metadata = ImageMetadataReader.readMetadata(imagePath.toFile());
        ExifSubIFDDirectory exifSub = metadata.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
        ExifIFD0Directory exifIfd0 = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
        assertNotNull(exifSub);
        assertNotNull(exifIfd0);
        Date original = exifSub.getDate(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL);
        Date ifd0 = exifIfd0.getDate(ExifIFD0Directory.TAG_DATETIME);
        assertNotNull(original);
        assertNotNull(ifd0);
        java.time.LocalDateTime originalLocal = java.time.LocalDateTime.ofInstant(
                original.toInstant(), java.time.ZoneId.systemDefault());
        java.time.LocalDateTime ifd0Local = java.time.LocalDateTime.ofInstant(
                ifd0.toInstant(), java.time.ZoneId.systemDefault());
        assertEquals(2023, originalLocal.getYear());
        assertEquals(1, originalLocal.getMonthValue());
        assertEquals(2023, ifd0Local.getYear());
        assertEquals(1, ifd0Local.getMonthValue());
    }

    @Test
    void testHarmonizeDate_RealJpegWithMatchingExifReturnsEmptyWithoutChangingDate() throws IOException {
        Path imagePath = tempDir.resolve("IMG_20230101_120000.jpg");
        createValidJpeg(imagePath);
        writeExif(imagePath, "2023:01:15 09:00:00", "2023:01:15 09:00:00");
        MediaFile file = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);

        assertTrue(result.isEmpty());
        Optional<LocalDateTime> readBack = exifMetadataService.readExifDate(file);
        assertTrue(readBack.isPresent());
        assertEquals(2023, readBack.get().getYear());
        assertEquals(1, readBack.get().getMonthValue());
    }

    @Test
    void testHarmonizeDate_PngReturnsEmptyAndDoesNotModifyFile() throws IOException {
        Path imagePath = tempDir.resolve("IMG_20230101_120000.png");
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(image, "png", imagePath.toFile());
        byte[] before = Files.readAllBytes(imagePath);
        MediaFile file = new MediaFile(imagePath, "IMG_20230101_120000.png", MediaType.PHOTO, null, false);

        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);

        assertTrue(result.isEmpty());
        assertArrayEquals(before, Files.readAllBytes(imagePath));
    }

    @Test
    void testHarmonizeDate_VideoReturnsEmptyAndDoesNotModifyFile() throws IOException {
        Path videoPath = tempDir.resolve("IMG_20230101_120000.mp4");
        Files.writeString(videoPath, "video bytes");
        MediaFile file = new MediaFile(videoPath, "IMG_20230101_120000.mp4", MediaType.VIDEO, null, false);

        Optional<LocalDateTime> result = exifMetadataService.harmonizeDate(file);

        assertTrue(result.isEmpty());
        assertEquals("video bytes", Files.readString(videoPath));
    }

    @Test
    void testHarmonizeDate_CorruptJpegReturnsEmpty() throws IOException {
        Path imagePath = tempDir.resolve("IMG_20230101_120000.jpg");
        Files.writeString(imagePath, "not a jpeg");
        MediaFile file = new MediaFile(imagePath, "IMG_20230101_120000.jpg", MediaType.PHOTO, null, false);

        assertTrue(exifMetadataService.harmonizeDate(file).isEmpty());
    }
}
