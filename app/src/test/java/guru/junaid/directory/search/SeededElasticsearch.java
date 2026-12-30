package guru.junaid.directory.search;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.TextEmbedder;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import tools.jackson.databind.json.JsonMapper;

final class SeededElasticsearch implements AutoCloseable {

    static final String READER = "directory_reader";
    static final String PASSWORD = "reader-pass";

    private static final String READ_ONLY_ROLE = """
            {"cluster": [], "indices": [{"names": ["links", "categories"], "privileges": ["read"]}]}
            """;
    private static final String READER_USER = """
            {"password": "%s", "roles": ["%s"]}
            """.formatted(PASSWORD, READER);

    private final JsonMapper json = new JsonMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    private final ElasticsearchContainer container =
            new ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:9.5.9")
                    .withEnv("ES_JAVA_OPTS", "-Xms1g -Xmx1g")
                    .withEnv("xpack.security.http.ssl.enabled", "false")
                    .withPassword(PASSWORD)
                    .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=green")
                            .forPort(9200)
                            .withBasicCredentials("elastic", PASSWORD)
                            .withStartupTimeout(Duration.ofMinutes(3)));

    void start() {
        container.start();
    }

    String url() {
        return "http://" + container.getHttpHostAddress();
    }

    void seed(TextEmbedder embedder) throws Exception {
        put("/links", mapping("links"));
        put("/categories", mapping("categories"));

        List<String[]> categories = rows("categories.tsv");
        Map<String, String[]> categoriesById = categories.stream().collect(toMap(row -> row[0], Function.identity()));

        index("categories", categories.stream().map(SeededElasticsearch::category).toList());
        index("links", rows("links.tsv").stream()
                .map(row -> link(row, categoriesById.get(row[1]), embedder))
                .toList());

        put("/_security/role/" + READER, READ_ONLY_ROLE);
        put("/_security/user/" + READER, READER_USER);
    }

    HttpResponse<String> call(String method, String path, String body) throws IOException, InterruptedException {
        String credentials = Base64.getEncoder().encodeToString(("elastic:" + PASSWORD).getBytes(UTF_8));
        String contentType = path.startsWith("/_bulk") ? "application/x-ndjson" : "application/json";

        HttpRequest request = HttpRequest.newBuilder(URI.create(url() + path))
                .header("Authorization", "Basic " + credentials)
                .header("Content-Type", contentType)
                .method(method, BodyPublishers.ofString(body))
                .build();

        return http.send(request, BodyHandlers.ofString());
    }

    @Override
    public void close() {
        http.close();
        container.stop();
    }

    private void put(String path, String body) throws Exception {
        HttpResponse<String> response = call("PUT", path, body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private void index(String index, List<Map<String, Object>> documents) throws Exception {
        var body = new StringBuilder();

        for (Map<String, Object> document : documents) {
            body.append(json.writeValueAsString(Map.of("index", Map.of("_index", index, "_id", document.get("id").toString()))))
                    .append('\n')
                    .append(json.writeValueAsString(document))
                    .append('\n');
        }

        assertThat(call("POST", "/_bulk?refresh=true", body.toString()).body()).contains("\"errors\":false");
    }

    private static Map<String, Object> category(String[] row) {
        Map<String, Object> category = new HashMap<>(Map.of(
                "id", Long.valueOf(row[0]),
                "name", row[2],
                "slug", row[3],
                "path", row[4],
                "id_path", row[5],
                "top", row[6],
                "link_count", Integer.valueOf(row[7]),
                "subtree_count", Integer.valueOf(row[8])));

        category.put("parent_id", row[1].isEmpty() ? null : Long.valueOf(row[1]));

        return category;
    }

    private static Map<String, Object> link(String[] row, String[] category, TextEmbedder embedder) {
        return Map.of(
                "id", Long.valueOf(row[0]),
                "category_id", Long.valueOf(row[1]),
                "url", row[2],
                "title", row[3],
                "description", row[4],
                "status", "approved",
                "embedding", signed(embedder.document(category[4], row[3], row[4])),
                "category", Map.of("name", category[2], "slug", category[3], "path", category[4], "top", category[6]));
    }

    private static int[] signed(byte[] vector) {
        int[] values = new int[vector.length];
        Arrays.setAll(values, index -> vector[index]);

        return values;
    }

    static List<String[]> rows(String name) throws IOException {
        var table = new ClassPathResource("search/" + name).getContentAsString(UTF_8);

        return table.lines().map(line -> line.split("\t", -1)).toList();
    }

    private static String mapping(String index) throws IOException {
        return Files.readString(Path.of("../elasticsearch", index + ".json"));
    }
}
