package guru.junaid.directory.proof;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.pem.PemSslStoreBundle;
import org.springframework.boot.ssl.pem.PemSslStoreDetails;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnExpression("!'${KUBERNETES_URL:}'.isBlank()")
class ConnectorPod {

    private static final String NAMESPACE = "/api/v1/namespaces/zig-cdc";
    private static final String ORDER = NAMESPACE + "/configmaps/zig-cdc-rebuild";
    private static final String POD = NAMESPACE + "/pods/zig-cdc-0";
    private static final String LOG = POD + "/log?container=zig-cdc&limitBytes=1000000";
    private static final MediaType MERGE_PATCH = MediaType.valueOf("application/merge-patch+json");

    private static final Duration CONNECT_LIMIT = Duration.ofSeconds(5);
    private static final Duration READ_LIMIT = Duration.ofSeconds(10);

    record Order(String version, String requested, String finished) {}

    record Pod(String uid, boolean isLeaving, String rebuild, boolean isRunning, boolean isBroken) {

        private static final Set<String> CANNOT_START = Set.of("CreateContainerConfigError", "ErrImagePull", "InvalidImageName");

        static Pod of(JsonNode pod) {
            var metadata = pod.path("metadata");
            var preparation = stateOf(pod, "initContainerStatuses", "start-over");
            var connector = stateOf(pod, "containerStatuses", "zig-cdc");
            var isPrepared = preparation.has("terminated") && !hasFailed(preparation);

            return new Pod(
                    metadata.path("uid").asString(),
                    metadata.has("deletionTimestamp"),
                    isPrepared ? preparation.path("terminated").path("message").asString("") : null,
                    connector.has("running"),
                    Stream.of(preparation, connector).anyMatch(Pod::hasFailed));
        }

        private static JsonNode stateOf(JsonNode pod, String statuses, String container) {
            return pod.path("status").path(statuses).valueStream()
                    .filter(status -> container.equals(status.path("name").asString("")))
                    .map(status -> status.path("state"))
                    .findFirst()
                    .orElse(pod.path("none"));
        }

        private static boolean hasFailed(JsonNode state) {
            var reason = state.path("waiting").path("reason").asString("");

            return state.path("terminated").path("exitCode").asInt(0) != 0
                    || reason.endsWith("BackOff")
                    || CANNOT_START.contains(reason);
        }
    }

    private final RestClient api;

    ConnectorPod(@Value("${KUBERNETES_URL}") String url,
                 @Value("${KUBERNETES_TOKEN:}") String token,
                 @Value("${KUBERNETES_TOKEN_FILE:}") String tokenFile,
                 @Value("${KUBERNETES_CA:}") String authority) {
        Supplier<String> current = tokenFile.isBlank() ? () -> token : () -> read(Path.of(tokenFile));

        this.api = HttpClients.builder(url, CONNECT_LIMIT, READ_LIMIT, trusting(authority))
                .defaultRequest(request -> request.header(HttpHeaders.AUTHORIZATION, "Bearer " + current.get().strip()))
                .build();
    }

    Order order() {
        var found = api.get().uri(ORDER).retrieve().body(JsonNode.class);
        var data = found.path("data");

        return new Order(
                found.path("metadata").path("resourceVersion").asString(),
                data.path("requested").asString(null),
                data.path("finished").asString(null));
    }

    void request(Order last, Instant moment) {
        write(last, "requested", moment.toString());
    }

    void finish(Order order, String result) {
        write(order, "finished", result);
    }

    Optional<Pod> pod() {
        try {
            return Optional.of(Pod.of(api.get().uri(POD).retrieve().body(JsonNode.class)));
        } catch (HttpClientErrorException.NotFound absent) {
            return Optional.empty();
        }
    }

    void replace(Pod pod) {
        api.method(HttpMethod.DELETE)
                .uri(POD)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("preconditions", Map.of("uid", pod.uid())))
                .retrieve()
                .toBodilessEntity();
    }

    String log() {
        var text = api.get().uri(LOG).retrieve().body(String.class);

        return text == null ? "" : text;
    }

    private void write(Order read, String name, String value) {
        api.patch()
                .uri(ORDER)
                .contentType(MERGE_PATCH)
                .body(Map.of("data", Map.of(name, value), "metadata", Map.of("resourceVersion", read.version())))
                .retrieve()
                .toBodilessEntity();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static SslBundle trusting(String authority) {
        if (authority.isBlank()) {
            return SslBundle.systemDefault();
        }

        return SslBundle.of(new PemSslStoreBundle(null, PemSslStoreDetails.forCertificate(authority)));
    }
}
