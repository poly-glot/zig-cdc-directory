package guru.junaid.directory.proof;

import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
class SearchCluster {

    private static final String NORMAL_REFRESH = """
            {"index": {"refresh_interval": null}}""";

    private static final Duration CONNECT_LIMIT = Duration.ofSeconds(5);
    private static final Duration READ_LIMIT = Duration.ofSeconds(90);

    private final RestClient http;

    SearchCluster(@Value("${spring.elasticsearch.uris}") String url, SearchKey key) {
        var builder = HttpClients.builder(url, CONNECT_LIMIT, READ_LIMIT);
        key.authorization().ifPresent(value -> builder.defaultHeader(HttpHeaders.AUTHORIZATION, value));
        this.http = builder.build();
    }

    long count(String index, Map<String, ?> query) {
        var answer = post("/" + index + "/_count", Map.of("query", query));

        return complete(answer).path("count").asLong();
    }

    JsonNode search(String index, Map<String, ?> body) {
        return complete(post("/" + index + "/_search", body));
    }

    void refresh(String indices) {
        http.post().uri("/" + indices + "/_refresh").retrieve().toBodilessEntity();
    }

    boolean exists(String index) {
        return http.head()
                .uri("/" + index)
                .retrieve()
                .onStatus(status -> status == HttpStatus.NOT_FOUND, (request, response) -> {})
                .toBodilessEntity()
                .getStatusCode()
                .is2xxSuccessful();
    }

    void recreate(String index, String mapping) {
        http.delete().uri("/" + index + "?ignore_unavailable=true").retrieve().toBodilessEntity();
        http.put().uri("/" + index).contentType(MediaType.APPLICATION_JSON).body(mapping).retrieve().toBodilessEntity();
    }

    void endBulkLoad(String indices) {
        http.put()
                .uri("/" + indices + "/_settings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(NORMAL_REFRESH)
                .retrieve()
                .toBodilessEntity();
        refresh(indices);
    }

    private JsonNode post(String path, Map<String, ?> body) {
        return http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
    }

    private static JsonNode complete(JsonNode answer) {
        if (answer.path("timed_out").asBoolean(false) || answer.path("_shards").path("failed").asInt(0) > 0) {
            throw new IllegalStateException("Elasticsearch answered for only part of the index");
        }

        return answer;
    }
}
