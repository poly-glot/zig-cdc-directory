package guru.junaid.directory.proof;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class ConnectorContainer {

    private static final String PROJECT = "zigcdc-demo";
    private static final int FRAME_HEADER = 8;
    private static final List<Integer> RECENT_LINES = List.of(2_000, 20_000);
    private static final Duration OUT_OF_ORDER = Duration.ofSeconds(1);

    record State(String project, int restarts, Instant startedAt, String status) {

        boolean isRunning() {
            return "running".equals(status);
        }
    }

    private final RestClient docker;
    private final boolean unmanaged;

    ConnectorContainer(@Value("${DOCKER_URL:http://127.0.0.1:2375}") String url,
                       @Value("${CONNECTOR_CONTAINER:zigcdc-demo-cdc}") String name) {
        this.docker = HttpClients.to(url + "/containers/" + name, HttpClients.READ_LIMIT);
        this.unmanaged = url.isBlank();
    }

    boolean isUnmanaged() {
        return unmanaged;
    }

    String logs(Instant since) {
        for (var lines : RECENT_LINES) {
            var recent = read("tail=" + lines);
            if (reachesBefore(since, recent)) {
                return linesFrom(since, recent);
            }
        }

        return read("since=%d.%09d".formatted(since.getEpochSecond(), since.getNano()));
    }

    Long memoryBytes() {
        if (unmanaged) {
            return null;
        }

        var stats = docker.get().uri("/stats?stream=false&one-shot=true").retrieve().body(JsonNode.class);

        return memoryOf(stats);
    }

    Long binaryBytes() {
        if (unmanaged) {
            return null;
        }

        var headers = docker.head().uri("/archive?path=/zig-cdc").retrieve().toBodilessEntity().getHeaders();
        var stat = Base64.getDecoder().decode(headers.getFirst("X-Docker-Container-Path-Stat"));

        return JsonMapper.shared().readTree(stat).path("size").asLong();
    }

    State state() {
        return docker.get().uri("/json").retrieve().body(State.class);
    }

    void stop() {
        requireOwn();
        docker.post().uri("/stop").retrieve().toBodilessEntity();
    }

    void start() {
        requireOwn();
        docker.post().uri("/start").retrieve().toBodilessEntity();
    }

    static long memoryOf(JsonNode stats) {
        var memory = stats.path("memory_stats");
        var usage = memory.path("usage").asLong();
        if (usage == 0) {
            throw new IllegalStateException("The connector is not running");
        }

        return usage - memory.path("stats").path("inactive_file").asLong();
    }

    static String demultiplex(byte[] frames) {
        var text = new ByteArrayOutputStream(frames.length);
        var buffer = ByteBuffer.wrap(frames);

        while (buffer.remaining() >= FRAME_HEADER) {
            var length = buffer.position(buffer.position() + 4).getInt();
            var payload = new byte[Math.min(length, buffer.remaining())];
            buffer.get(payload);
            text.writeBytes(payload);
        }

        return text.toString(StandardCharsets.UTF_8);
    }

    private String read(String range) {
        var frames = docker.get()
                .uri("/logs?stdout=1&stderr=1&timestamps=1&" + range)
                .retrieve()
                .body(byte[].class);

        return frames == null ? "" : demultiplex(frames);
    }

    private static boolean reachesBefore(Instant since, String log) {
        var oldest = log.lines().findFirst().orElse("");

        return isStampedBefore(since.minus(OUT_OF_ORDER), oldest);
    }

    private static String linesFrom(Instant since, String log) {
        return log.lines()
                .filter(line -> !isStampedBefore(since, line))
                .collect(Collectors.joining("\n"));
    }

    private static boolean isStampedBefore(Instant moment, String line) {
        try {
            return Instant.parse(line.substring(0, Math.max(0, line.indexOf(' ')))).isBefore(moment);
        } catch (DateTimeParseException notStamped) {
            return false;
        }
    }

    private void requireOwn() {
        if (!PROJECT.equals(state().project())) {
            throw new IllegalStateException("The connector container is not part of " + PROJECT);
        }
    }
}
