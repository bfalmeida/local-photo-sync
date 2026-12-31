package com.github.bfalmeida.photosync.model;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class MediaFileTest {

    @Test
    void constructsWithoutDateOrWhatsAppFlag() {
        Path path = Path.of("photo.jpg");

        MediaFile file = new MediaFile(path, "photo.jpg", MediaType.PHOTO);

        assertThat(file.path()).isEqualTo(path);
        assertThat(file.fileName()).isEqualTo("photo.jpg");
        assertThat(file.mediaType()).isEqualTo(MediaType.PHOTO);
        assertThat(file.dateTime()).isNull();
        assertThat(file.whatsApp()).isFalse();
    }

    @Test
    void constructsWithDateAndKeepsNonWhatsAppDefault() {
        Path path = Path.of("video.mp4");
        LocalDateTime dateTime = LocalDateTime.of(2024, 5, 6, 7, 8);

        MediaFile file = new MediaFile(path, "video.mp4", MediaType.VIDEO, dateTime);

        assertThat(file.path()).isEqualTo(path);
        assertThat(file.fileName()).isEqualTo("video.mp4");
        assertThat(file.mediaType()).isEqualTo(MediaType.VIDEO);
        assertThat(file.dateTime()).isEqualTo(dateTime);
        assertThat(file.whatsApp()).isFalse();
    }
}
