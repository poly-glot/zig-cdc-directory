package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ConnectorContainerTest {

    @Test
    void joinsTheFramesOfBothStreams() {
        var frames = new ByteArrayOutputStream();
        frames.writeBytes(frame(1, "one\n"));
        frames.writeBytes(frame(2, "two ›\n"));

        assertThat(ConnectorContainer.demultiplex(frames.toByteArray())).isEqualTo("one\ntwo ›\n");
    }

    @Test
    void memoryLeavesOutTheInactiveFileCacheAsDockerStatsDoes() {
        var stats = JsonMapper.shared().readTree("""
                {"memory_stats":{"usage":7999488,"stats":{"inactive_file":815104}}}""");

        assertThat(ConnectorContainer.memoryOf(stats)).isEqualTo(7184384);
    }

    @Test
    void aRecentChangeIsReadFromTheEndOfTheLog() throws IOException {
        var asked = new ArrayList<String>();
        var tail = "2026-12-29T14:00:00Z long before\n2026-12-29T14:18:53Z at the change\n";

        assertThat(logs(asked, tail)).isEqualTo("2026-12-29T14:18:53Z at the change");
        assertThat(asked).singleElement().asString().contains("tail=");
    }

    @Test
    void aChangeOlderThanTheEndOfTheLogIsReadInFull() throws IOException {
        var asked = new ArrayList<String>();
        var tail = "2026-12-29T14:18:52.500Z too close to be sure\n2026-12-29T14:18:54Z after\n";

        assertThat(logs(asked, tail)).isEqualTo("everything since");
        assertThat(asked).hasSize(3).last().asString().endsWith("since=1798553933.000000000");
    }

    private static String logs(List<String> asked, String tail) throws IOException {
        var docker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        docker.createContext("/", exchange -> {
            var query = exchange.getRequestURI().getQuery();
            asked.add(query);

            var body = frame(1, query.contains("tail=") ? tail : "everything since");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        docker.start();

        try {
            var container = new ConnectorContainer("http://127.0.0.1:" + docker.getAddress().getPort(), "cdc");

            return container.logs(Instant.parse("2026-12-29T14:18:53Z"));
        } finally {
            docker.stop(0);
        }
    }

    private static byte[] frame(int stream, String text) {
        var payload = text.getBytes(StandardCharsets.UTF_8);

        return ByteBuffer.allocate(8 + payload.length)
                .put((byte) stream)
                .position(4)
                .putInt(payload.length)
                .put(payload)
                .array();
    }
}
