package com.github.bfalmeida.photosync.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SyncPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void bindsDefaultValues() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            SyncProperties properties = context.getBean(SyncProperties.class);
            assertThat(properties.threads()).isEqualTo(4);
            assertThat(properties.photoFolder()).isEqualTo("Photos");
            assertThat(properties.videoFolder()).isEqualTo("Videos");
            assertThat(properties.whatsAppFolder()).isEqualTo("WhatsApp");
            assertThat(properties.taskTimeoutMinutes()).isEqualTo(120);
        });
    }

    @Test
    void bindsCustomValues() {
        contextRunner
                .withPropertyValues(
                        "sync.threads=8",
                        "sync.photo-folder=Images",
                        "sync.video-folder=Movies",
                        "sync.whatsapp-folder=WA",
                        "sync.task-timeout-minutes=15")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    SyncProperties properties = context.getBean(SyncProperties.class);
                    assertThat(properties.threads()).isEqualTo(8);
                    assertThat(properties.photoFolder()).isEqualTo("Images");
                    assertThat(properties.videoFolder()).isEqualTo("Movies");
                    assertThat(properties.whatsAppFolder()).isEqualTo("WA");
                    assertThat(properties.taskTimeoutMinutes()).isEqualTo(15);
                });
    }

    @Test
    void trimsFolderNames() {
        SyncProperties properties = new SyncProperties(4, " Photos ", " Videos ", " WhatsApp ", 120);
        assertThat(properties.photoFolder()).isEqualTo("Photos");
        assertThat(properties.videoFolder()).isEqualTo("Videos");
        assertThat(properties.whatsAppFolder()).isEqualTo("WhatsApp");
    }

    @Test
    void rejectsBlankFolderName() {
        assertThatThrownBy(() -> new SyncProperties(4, " ", "Videos", "WhatsApp", 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.photo-folder");
    }

    @Test
    void rejectsFolderNameWithPathSeparatorsOrTraversal() {
        assertThatThrownBy(() -> new SyncProperties(4, "../Photos", "Videos", "WhatsApp", 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.photo-folder");
        assertThatThrownBy(() -> new SyncProperties(4, "Photos", "a/b", "WhatsApp", 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.video-folder");
        assertThatThrownBy(() -> new SyncProperties(4, "Photos", "Videos", "..", 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.whatsapp-folder");
    }

    @Test
    void rejectsNonPositiveThreadsAndTimeout() {
        assertThatThrownBy(() -> new SyncProperties(0, "Photos", "Videos", "WhatsApp", 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.threads");
        assertThatThrownBy(() -> new SyncProperties(4, "Photos", "Videos", "WhatsApp", 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.task-timeout-minutes");
    }

    @Configuration
    @EnableConfigurationProperties(SyncProperties.class)
    static class TestConfig {
    }
}
