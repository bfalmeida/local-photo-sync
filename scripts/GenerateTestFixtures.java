import org.apache.commons.imaging.Imaging;
import org.apache.commons.imaging.common.ImageMetadata;
import org.apache.commons.imaging.formats.jpeg.JpegImageMetadata;
import org.apache.commons.imaging.formats.jpeg.exif.ExifRewriter;
import org.apache.commons.imaging.formats.tiff.TiffImageMetadata;
import org.apache.commons.imaging.formats.tiff.constants.ExifTagConstants;
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputDirectory;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputSet;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Regenerates the small binary media fixtures used by tests and the CLI
 * regression dataset. All files are generated synthetically from scratch
 * (no third-party media or licensing concerns).
 *
 * Usage (from project root):
 *   mvn -q dependency:build-classpath -Dmdep.outputFile=/tmp/cp.txt
 *   javac -cp "$(cat /tmp/cp.txt)" -d /tmp scripts/GenerateTestFixtures.java
 *   java -cp "/tmp:$(cat /tmp/cp.txt)" GenerateTestFixtures "$PWD"
 */
public class GenerateTestFixtures {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Path resources = root.resolve("src/test/resources/metadata-tests");
        Path dataset = root.resolve("test-dataset/source");
        Files.createDirectories(resources);
        Files.createDirectories(dataset);

        BufferedImage img = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(30, 120, 200));
        g.fillRect(0, 0, 32, 24);
        g.setColor(Color.WHITE);
        g.fillRect(4, 4, 12, 8);
        g.dispose();

        // Real JPEG with DateTimeOriginal and IFD0 DateTime
        Path exifJpeg = resources.resolve("test_image.jpg");
        ImageIO.write(img, "jpg", exifJpeg.toFile());
        TiffOutputSet outputSet = new TiffOutputSet();
        TiffOutputDirectory rootDir = outputSet.getOrCreateRootDirectory();
        rootDir.add(TiffTagConstants.TIFF_TAG_DATE_TIME, "2021:06:15 10:30:00");
        TiffOutputDirectory exifDir = outputSet.getOrCreateExifDirectory();
        exifDir.add(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL, "2021:06:15 10:30:00");
        Path tmpJpeg = resources.resolve(".test_image.jpg.tmp");
        try (FileOutputStream fos = new FileOutputStream(tmpJpeg.toFile())) {
            new ExifRewriter().updateExifMetadataLossless(exifJpeg.toFile(), fos, outputSet);
        }
        Files.move(tmpJpeg, exifJpeg, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        // Real JPEG without EXIF
        Path noExif = resources.resolve("test_image_no_exif.jpg");
        ImageIO.write(img, "jpg", noExif.toFile());

        // Real PNG
        Path png = resources.resolve("test_image.png");
        ImageIO.write(img, "png", png.toFile());

        // Minimal MP4 and MOV with mvhd creation time (2022-03-20 12:00:00 UTC)
        long mp4Time = (java.time.Instant.parse("2022-03-20T12:00:00Z").getEpochSecond() + 2082844800L);
        byte[] ftyp = box("ftyp", concat("isom".getBytes(), int32(512), "isomiso2mp41".getBytes()));
        byte[] mvhd = box("mvhd", mvhdPayload(mp4Time));
        byte[] moov = box("moov", mvhd);
        byte[] mp4 = concat(ftyp, moov);
        Files.write(resources.resolve("test_video.mp4"), mp4);
        Files.write(resources.resolve("test_video.mov"), concat(box("ftyp", concat("qt  ".getBytes(), int32(0), "qt  ".getBytes())), moov));

        // Corrupt/truncated JPEG
        Files.write(resources.resolve("corrupt_image.jpg"), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0, 0x10, 'J'});

        // WhatsApp-named variants
        Files.copy(exifJpeg, resources.resolve("IMG-20230301-WA0001.jpg"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.write(resources.resolve("IMG-20230301-WA0002.mp4"), mp4);

        // Dataset: valid non-empty media with matching names
        Files.copy(exifJpeg, dataset.resolve("IMG_20230101_120000.jpg"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(png, dataset.resolve("IMG_20230501_120000.png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(resources.resolve("test_video.mov"), dataset.resolve("MOV_20230601_120000.mov"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(noExif, dataset.resolve("random_photo.jpg"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.write(dataset.resolve("random_video.mp4"), mp4);
        Files.write(dataset.resolve("VID_20230201_120000.mp4"), mp4);
        Files.copy(noExif, dataset.resolve("WhatsApp_Image_20230301_120000.jpg"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.write(dataset.resolve("WhatsApp_Video_20230401_120000.mp4"), mp4);
        Files.copy(noExif, dataset.resolve("totally_undated.jpg"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    static byte[] mvhdPayload(long creationTime) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{0, 0, 0, 0}); // version + flags
        out.writeBytes(int32(creationTime));
        out.writeBytes(int32(creationTime));
        out.writeBytes(int32(1000)); // timescale
        out.writeBytes(int32(0)); // duration
        out.writeBytes(int32(0x00010000)); // rate
        out.writeBytes(new byte[]{1, 0}); // volume
        out.writeBytes(new byte[10]); // reserved
        out.writeBytes(int32(0x00010000)); out.writeBytes(int32(0)); out.writeBytes(int32(0));
        out.writeBytes(int32(0)); out.writeBytes(int32(0x00010000)); out.writeBytes(int32(0));
        out.writeBytes(int32(0)); out.writeBytes(int32(0)); out.writeBytes(int32(0x40000000));
        out.writeBytes(new byte[24]); // pre_defined
        out.writeBytes(int32(2)); // next_track_ID
        return out.toByteArray();
    }
    static byte[] box(String type, byte[] payload) { return concat(int32(8 + payload.length), type.getBytes(), payload); }
    static byte[] int32(long v) { return new byte[]{(byte)(v>>24),(byte)(v>>16),(byte)(v>>8),(byte)v}; }
    static byte[] concat(byte[]... arrays) { ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] a : arrays) o.writeBytes(a); return o.toByteArray(); }
}
