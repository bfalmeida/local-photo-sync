package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class PerceptualHashServiceTest {

    private PerceptualHashService perceptualHashService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        perceptualHashService = new PerceptualHashService();
    }

    @Test
    void testComputeHash_NonExistentFile() {
        Path path = tempDir.resolve("nonexistent.jpg");
        var result = perceptualHashService.computeHash(path);
        assertTrue(result.isEmpty());
    }

    @Test
    void testComputeHash_ValidImage() throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                img.setRGB(i, j, 0xFFFFFF);
            }
        }
        Path imagePath = tempDir.resolve("test.jpg");
        ImageIO.write(img, "jpg", imagePath.toFile());
        var result = perceptualHashService.computeHash(imagePath);
        assertTrue(result.isPresent());
    }

    @Test
    void testComputeHash_InvalidImageReturnsEmpty() throws Exception {
        Path invalid = tempDir.resolve("not-an-image.jpg");
        Files.writeString(invalid, "not an image");

        assertTrue(perceptualHashService.computeHash(invalid).isEmpty());
    }

    @Test
    void testHammingDistance_SameHash() {
        long hash = 0x12345678L;
        assertEquals(0, perceptualHashService.hammingDistance(hash, hash));
    }

    @Test
    void testHammingDistance_DifferentHash() {
        long hash1 = 0b10101010L;
        long hash2 = 0b01010101L;
        assertEquals(8, perceptualHashService.hammingDistance(hash1, hash2));
    }

    @Test
    void testAreSimilar_SameHash() {
        long hash = 0x12345678L;
        assertTrue(perceptualHashService.areSimilar(hash, hash, 10));
    }

    @Test
    void testAreSimilar_WithinThreshold() {
        long hash1 = 0b10101010L;
        long hash2 = 0b10101011L;
        assertTrue(perceptualHashService.areSimilar(hash1, hash2, 1));
    }

    @Test
    void testAreSimilar_ExceedsThreshold() {
        long hash1 = 0b11111111L;
        long hash2 = 0b00000000L;
        assertFalse(perceptualHashService.areSimilar(hash1, hash2, 7));
    }

    @Test
    void testAreSimilar_RejectsThresholdOutsideRange() {
        assertThrows(IllegalArgumentException.class, () -> perceptualHashService.areSimilar(0L, 0L, -1));
        assertThrows(IllegalArgumentException.class, () -> perceptualHashService.areSimilar(0L, 0L, 65));
        assertTrue(perceptualHashService.areSimilar(0L, Long.MAX_VALUE, 64));
    }

    @Test
    void testFindDuplicates_SameImageReturnsDuplicates() throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                img.setRGB(i, j, 0xFFFFFF);
            }
        }
        Path imagePath1 = tempDir.resolve("test1.jpg");
        Path imagePath2 = tempDir.resolve("test2.jpg");
        ImageIO.write(img, "jpg", imagePath1.toFile());
        ImageIO.write(img, "jpg", imagePath2.toFile());

        var duplicates = perceptualHashService.findDuplicates(List.of(imagePath1, imagePath2), 10);
        assertEquals(1, duplicates.size());
        assertEquals(0, duplicates.get(0).hammingDistance());
    }

    @Test
    void testFindDuplicates_NoDuplicates() throws Exception {
        BufferedImage img1 = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                img1.setRGB(i, j, 0x000000);
            }
        }
        BufferedImage img2 = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                img2.setRGB(i, j, 0xFFFFFF);
            }
        }
        Path imagePath1 = tempDir.resolve("black.jpg");
        Path imagePath2 = tempDir.resolve("white.jpg");
        ImageIO.write(img1, "jpg", imagePath1.toFile());
        ImageIO.write(img2, "jpg", imagePath2.toFile());

        var duplicates = perceptualHashService.findDuplicates(List.of(imagePath1, imagePath2), 0);
        assertTrue(duplicates.isEmpty());
    }

    @Test
    void testFindDuplicates_NearDuplicateResizedCompressedImageMatches() throws Exception {
        BufferedImage original = patternedImage(320, 240);
        Path originalPath = tempDir.resolve("original.png");
        ImageIO.write(original, "png", originalPath.toFile());

        BufferedImage resized = resize(original, 160, 120);
        Path compressedPath = tempDir.resolve("compressed.jpg");
        ImageIO.write(resized, "jpg", compressedPath.toFile());

        Optional<Long> originalHash = perceptualHashService.computeHash(originalPath);
        Optional<Long> compressedHash = perceptualHashService.computeHash(compressedPath);
        assertTrue(originalHash.isPresent());
        assertTrue(compressedHash.isPresent());
        int distance = perceptualHashService.hammingDistance(originalHash.get(), compressedHash.get());
        assertTrue(distance <= 10, "Near-duplicate distance should be within threshold, was " + distance);

        List<PerceptualHashService.DuplicatePair> duplicates =
                perceptualHashService.findDuplicates(List.of(originalPath, compressedPath), 10);
        assertEquals(1, duplicates.size());
        assertEquals(distance, duplicates.get(0).hammingDistance());
    }

    @Test
    void testFindDuplicates_ReportsOnlyPairsWithinThresholdDespiteTransitiveNeighbours() throws Exception {
        PerceptualHashService service = spy(new PerceptualHashService());
        Path a = tempDir.resolve("a.jpg");
        Path b = tempDir.resolve("b.jpg");
        Path c = tempDir.resolve("c.jpg");
        doReturn(Optional.of(0b00000L)).when(service).computeHash(a);
        doReturn(Optional.of(0b00011L)).when(service).computeHash(b);
        doReturn(Optional.of(0b01100L)).when(service).computeHash(c);

        List<PerceptualHashService.DuplicatePair> duplicates =
                service.findDuplicates(List.of(a, b, c), 2);

        assertEquals(2, duplicates.size());
        assertTrue(duplicates.stream().allMatch(pair -> pair.hammingDistance() <= 2));
        assertFalse(duplicates.stream().anyMatch(pair ->
                (pair.file1().equals(b) && pair.file2().equals(c))
                        || (pair.file1().equals(c) && pair.file2().equals(b))));
    }

    @Test
    void testFindDuplicates_ComputesEachHashOnlyOnce() throws Exception {
        PerceptualHashService service = spy(new PerceptualHashService());
        BufferedImage image = patternedImage(64, 48);
        Path first = tempDir.resolve("first.png");
        Path second = tempDir.resolve("second.png");
        Path third = tempDir.resolve("third.png");
        ImageIO.write(image, "png", first.toFile());
        ImageIO.write(image, "png", second.toFile());
        ImageIO.write(image, "png", third.toFile());

        service.findDuplicates(List.of(first, second, third), 10);

        verify(service, times(1)).computeHash(first);
        verify(service, times(1)).computeHash(second);
        verify(service, times(1)).computeHash(third);
    }

    @Test
    void testFindDuplicates_SkipsUnreadableFilesAndValidatesThreshold() {
        Path missing = tempDir.resolve("missing.jpg");
        assertTrue(perceptualHashService.findDuplicates(List.of(missing), 10).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> perceptualHashService.findDuplicates(List.of(missing), -1));
        assertThrows(IllegalArgumentException.class,
                () -> perceptualHashService.findDuplicates(List.of(missing), 65));
    }

    private BufferedImage patternedImage(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(30, 60, 110));
        g.fillRect(0, 0, width, height);
        g.setColor(new Color(230, 180, 40));
        g.fillRect(width / 8, height / 6, width / 3, height / 2);
        g.setColor(new Color(20, 170, 90));
        g.fillOval(width / 2, height / 3, width / 3, height / 2);
        g.setColor(Color.WHITE);
        g.fillRect(width * 2 / 3, height / 10, width / 5, height / 4);
        g.dispose();
        return image;
    }

    private BufferedImage resize(BufferedImage source, int width, int height) {
        BufferedImage resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = resized.createGraphics();
        g.drawImage(source, 0, 0, width, height, null);
        g.dispose();
        return resized;
    }
}
