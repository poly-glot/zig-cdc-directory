package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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

    @ParameterizedTest
    @ValueSource(strings = {"another-project", "zigcdc-demo"})
    void onlyTheDemosOwnConnectorIsStoppedOrStarted(String project) throws IOException {
        var state = """
                {"project":"%s","restarts":0,"startedAt":"2026-12-29T14:18:15Z","status":"running"}""".formatted(project);

        try (var docker = new StubServer("application/json", uri -> state.getBytes(StandardCharsets.UTF_8))) {
            var container = new ConnectorContainer(docker.url(), "cdc");

            if ("zigcdc-demo".equals(project)) {
                container.stop();
                container.start();
                assertThat(docker.asked()).contains("/containers/cdc/stop", "/containers/cdc/start");
                return;
            }

            assertThatThrownBy(container::stop).hasMessageContaining("not part of zigcdc-demo");
            assertThatThrownBy(container::start).hasMessageContaining("not part of zigcdc-demo");
            assertThat(docker.asked()).containsOnly("/containers/cdc/json");
        }
    }

    @ParameterizedTest
    @CsvSource({"'', true", "'  ', true", "http://docker-proxy:2375, false"})
    void theConnectorIsUnmanagedWithoutADockerAddress(String url, boolean unmanaged) {
        assertThat(new ConnectorContainer(url, "cdc").isUnmanaged()).isEqualTo(unmanaged);
    }

    @Test
    void anUnmanagedConnectorHasNoFiguresAndNothingIsAsked() {
        var container = new ConnectorContainer("", "cdc");

        assertThat(container.memoryBytes()).isNull();
        assertThat(container.binaryBytes()).isNull();
    }

    private static String logs(List<String> asked, String tail) throws IOException {
        try (var docker = new StubServer("application/octet-stream",
                uri -> frame(1, uri.getQuery().contains("tail=") ? tail : "everything since"))) {
            var log = new ConnectorContainer(docker.url(), "cdc").logs(Instant.parse("2026-12-29T14:18:53Z"));
            asked.addAll(docker.asked());

            return log;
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
