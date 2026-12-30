package guru.junaid.directory.proof;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class Telemetry {

    private static final Duration FRESH = Duration.ofSeconds(5);

    private record Lag(double seconds, Instant at) {}

    private final AtomicReference<Lag> lag = new AtomicReference<>();
    private final InstantSource clock;

    @Autowired
    Telemetry() {
        this(InstantSource.system());
    }

    Telemetry(InstantSource clock) {
        this.clock = clock;
    }

    @PostMapping("/v1/metrics")
    Map<String, Object> metrics(@RequestBody JsonNode payload) {
        lagOf(payload).ifPresent(seconds -> lag.set(new Lag(seconds, clock.instant())));

        return Map.of();
    }

    @PostMapping("/v1/traces")
    Map<String, Object> traces() {
        return Map.of();
    }

    Double behindSeconds() {
        var latest = lag.get();
        if (latest == null || Duration.between(latest.at(), clock.instant()).compareTo(FRESH) > 0) {
            return null;
        }

        return latest.seconds();
    }

    static OptionalDouble lagOf(JsonNode payload) {
        return payload.path("resourceMetrics").valueStream()
                .flatMap(resource -> resource.path("scopeMetrics").valueStream())
                .flatMap(scope -> scope.path("metrics").valueStream())
                .filter(metric -> "cdc.replication.lag".equals(metric.path("name").asString("")))
                .map(metric -> metric.path("gauge").path("dataPoints"))
                .filter(points -> !points.isEmpty())
                .mapToDouble(points -> number(points.get(points.size() - 1)))
                .findFirst();
    }

    private static double number(JsonNode point) {
        var value = point.has("asInt") ? point.path("asInt") : point.path("asDouble");

        return Double.parseDouble(value.asString());
    }
}
