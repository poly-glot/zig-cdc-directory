package guru.junaid.directory.proof;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

final class Recorded {

    private Recorded() {}

    static ConnectorLog connectorLog() {
        return ConnectorLog.parse(text("connector.log"));
    }

    static String text(String name) {
        try (var log = Recorded.class.getResourceAsStream("/proof/" + name)) {
            return new String(log.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
