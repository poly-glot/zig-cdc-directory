package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ConnectorLogTest {

    private final ConnectorLog log = Recorded.connectorLog();

    @Test
    void keepsEveryEchoedLineAsTheConnectorWroteIt() {
        assertThat(log.echoes()).hasSize(6).allSatisfy(echo -> assertThat(echo.line()).startsWith("{\"op\":"));
    }

    @Test
    void readsTheByQueryCounts() {
        assertThat(log.byQueries()).containsExactly(
                new ConnectorLog.ByQuery(Instant.parse("2026-12-29T14:18:53.717694633Z"), "links", 1),
                new ConnectorLog.ByQuery(Instant.parse("2026-12-29T14:18:54.410187133Z"), "links", 1));
    }

    @Test
    void ignoresLinesWithoutATimestamp() {
        assertThat(ConnectorLog.parse("{\"op\":\"c\"}\n\nnot a line").echoes()).isEmpty();
    }
}
