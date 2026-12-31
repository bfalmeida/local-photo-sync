package com.github.bfalmeida.photosync.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Computes a 64-bit perceptual difference hash (dHash) for images and finds
 * duplicate pairs whose hashes are within a caller-supplied Hamming distance.
 */
@Service
public class PerceptualHashService {
    private static final Logger LOG = LoggerFactory.getLogger(PerceptualHashService.class);
    private static final int MIN_THRESHOLD = 0;
    private static final int MAX_THRESHOLD = 64;
    private static final int HASH_WIDTH = 9;
    private static final int HASH_HEIGHT = 8;
    private static final int BRIGHTNESS_BIT = 63;

    public PerceptualHashService() {}

    /**
     * Decodes {@code path} once, resizes it to a 9x8 grayscale sample grid, and
     * computes a difference hash from horizontally adjacent pixel gradients.
     * The highest bit encodes mean brightness so flat dark and bright images
     * remain distinguishable even when all gradients are equal.
     */
    public Optional<Long> computeHash(Path path) {
        try {
            BufferedImage source = ImageIO.read(path.toFile());
            if (source == null) {
                return Optional.empty();
            }

            BufferedImage sample = new BufferedImage(HASH_WIDTH, HASH_HEIGHT, BufferedImage.TYPE_BYTE_GRAY);
            Graphics2D graphics = sample.createGraphics();
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(source, 0, 0, HASH_WIDTH, HASH_HEIGHT, null);
            } finally {
                graphics.dispose();
            }

            int[] pixels = sample.getRGB(0, 0, HASH_WIDTH, HASH_HEIGHT, null, 0, HASH_WIDTH);
            long hash = 0L;
            long luminanceSum = 0L;
            int bit = 0;
            for (int y = 0; y < HASH_HEIGHT; y++) {
                int rowStart = y * HASH_WIDTH;
                for (int x = 0; x < HASH_WIDTH; x++) {
                    int gray = pixels[rowStart + x] & 0xFF;
                    luminanceSum += gray;
                    if (bit < BRIGHTNESS_BIT && x < HASH_WIDTH - 1) {
                        int right = pixels[rowStart + x + 1] & 0xFF;
                        if (gray > right) {
                            hash |= 1L << bit;
                        }
                        bit++;
                    }
                }
            }
            long meanLuminance = luminanceSum / (HASH_WIDTH * HASH_HEIGHT);
            if (meanLuminance >= 128) {
                hash |= 1L << BRIGHTNESS_BIT;
            }
            return Optional.of(hash);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Error computing pHash for {}: {}", path, e.getMessage());
            return Optional.empty();
        }
    }

    public int hammingDistance(long hash1, long hash2) {
        return Long.bitCount(hash1 ^ hash2);
    }

    public boolean areSimilar(long hash1, long hash2, int threshold) {
        validateThreshold(threshold);
        return hammingDistance(hash1, hash2) <= threshold;
    }

    /**
     * Returns every pair of readable images whose perceptual hashes differ by
     * at most {@code threshold} bits. Each image is decoded exactly once and
     * similarity is evaluated pairwise, so every reported pair satisfies the
     * threshold even when transitive neighbours do not match each other.
     */
    public List<DuplicatePair> findDuplicates(List<Path> files, int threshold) {
        validateThreshold(threshold);
        List<HashedFile> hashedFiles = new ArrayList<>();
        for (Path file : files) {
            computeHash(file).ifPresent(hash -> hashedFiles.add(new HashedFile(file, hash)));
        }

        List<DuplicatePair> duplicates = new ArrayList<>();
        for (int i = 0; i < hashedFiles.size(); i++) {
            HashedFile first = hashedFiles.get(i);
            for (int j = i + 1; j < hashedFiles.size(); j++) {
                HashedFile second = hashedFiles.get(j);
                int distance = hammingDistance(first.hash(), second.hash());
                if (distance <= threshold) {
                    duplicates.add(new DuplicatePair(first.path(), second.path(), distance));
                }
            }
        }
        return duplicates;
    }

    private void validateThreshold(int threshold) {
        if (threshold < MIN_THRESHOLD || threshold > MAX_THRESHOLD) {
            throw new IllegalArgumentException(
                    "Threshold must be between " + MIN_THRESHOLD + " and " + MAX_THRESHOLD + ", got " + threshold);
        }
    }

    private record HashedFile(Path path, long hash) {}

    public record DuplicatePair(Path file1, Path file2, int hammingDistance) {}
}
