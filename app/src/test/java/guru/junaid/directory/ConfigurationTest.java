package guru.junaid.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class ConfigurationTest {

    @Test
    void thePortIsTheOneThePlatformGivesOr8300() throws IOException {
        assertThat(settings().getProperty("server.port")).isEqualTo("8300");
        assertThat(settings().withProperty("PORT", "8080").getProperty("server.port")).isEqualTo("8080");
    }

    @Test
    void elasticsearchIsGivenTimeToWake() throws IOException {
        var settings = settings();
        settings.setConversionService(new ApplicationConversionService());

        assertThat(settings.getProperty("spring.elasticsearch.connection-timeout", Duration.class)).hasSeconds(5);
        assertThat(settings.getProperty("spring.elasticsearch.socket-timeout", Duration.class)).hasSeconds(90);
    }

    private static MockEnvironment settings() throws IOException {
        var environment = new MockEnvironment();
        var file = new ClassPathResource("application.yml");
        new YamlPropertySourceLoader().load("application", file).forEach(environment.getPropertySources()::addLast);

        return environment;
    }
}
