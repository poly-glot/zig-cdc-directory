package guru.junaid.directory.proof;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

final class Recorded {

    private Recorded() {}

    static ConnectorLog connectorLog() {
        return ConnectorLog.parse(text("connector.log"));
    }

    static String text(String name) {
        try {
            return new ClassPathResource("proof/" + name).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
