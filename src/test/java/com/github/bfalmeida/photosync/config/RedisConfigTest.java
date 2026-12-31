package com.github.bfalmeida.photosync.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class RedisConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(RedisConfig.class);

    @Test
    void bindsDefaultConnectionSettings() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();

            LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
            assertThat(factory.getHostName()).isEqualTo("127.0.0.1");
            assertThat(factory.getPort()).isEqualTo(6379);
            assertThat(factory.getStandaloneConfiguration().getUsername()).isNull();
            assertThat(factory.getStandaloneConfiguration().getPassword())
                    .isEqualTo(RedisPassword.none());

            StringRedisTemplate template = context.getBean(StringRedisTemplate.class);
            assertThat(template.getConnectionFactory()).isSameAs(factory);
            assertThat(context.getBean(RedisConfig.class)).isNotNull();
        });
    }

    @Test
    void bindsCustomHostPortAndCredentials() {
        contextRunner
                .withPropertyValues(
                        "valkey.host=redis.local",
                        "valkey.port=6380",
                        "valkey.user=photo-sync",
                        "valkey.password=secret")
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    assertThat(factory.getHostName()).isEqualTo("redis.local");
                    assertThat(factory.getPort()).isEqualTo(6380);

                    RedisStandaloneConfiguration standalone = factory.getStandaloneConfiguration();
                    assertThat(standalone.getUsername()).isEqualTo("photo-sync");
                    assertThat(standalone.getPassword()).isEqualTo(RedisPassword.of("secret"));
                });
    }

    @Test
    void backsOffWhenValkeyIsDisabled() {
        contextRunner
                .withPropertyValues("valkey.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(RedisConfig.class);
                    assertThat(context).doesNotHaveBean(LettuceConnectionFactory.class);
                    assertThat(context).doesNotHaveBean(StringRedisTemplate.class);
                });
    }
}
