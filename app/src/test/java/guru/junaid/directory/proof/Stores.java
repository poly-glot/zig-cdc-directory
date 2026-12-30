package guru.junaid.directory.proof;

import static org.testcontainers.utility.MountableFile.forClasspathResource;

import guru.junaid.directory.mysql.MySqlFixture;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.mysql.MySQLContainer;

final class Stores implements AutoCloseable {

    private final MySQLContainer mysql = new MySQLContainer("mysql:8.4")
            .withDatabaseName("directory")
            .withCopyFileToContainer(
                    forClasspathResource("mysql-test-schema.sql"), "/docker-entrypoint-initdb.d/schema.sql");
    private final ElasticsearchContainer elasticsearch =
            new ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:9.5.9")
                    .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                    .withEnv("xpack.security.enabled", "false")
                    .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=green")
                            .forPort(9200)
                            .withStartupTimeout(Duration.ofMinutes(3)));

    Stores start() {
        mysql.start();
        elasticsearch.start();

        return this;
    }

    JdbcClient database() {
        return JdbcClient.create(source());
    }

    DataSource source() {
        return new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }

    SearchCluster search() {
        return new SearchCluster(url());
    }

    void seed() {
        var database = database();
        MySqlFixture.seed(database);

        var search = search();
        search.recreate("categories", mapping("categories"));
        search.recreate("links", mapping("links"));
    }

    void copy(long... categoryIds) {
        for (var id : categoryIds) {
            copyCategory(id);
        }
    }

    void copyLinksOf(long... categoryIds) {
        for (var id : categoryIds) {
            copyLinks(id);
        }
    }

    void write(String index, Object id, Map<String, Object> document) {
        RestClient.create(url()).put()
                .uri("/" + index + "/_doc/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(document)
                .retrieve()
                .toBodilessEntity();
    }

    String settings(String index) {
        return RestClient.create(url()).get().uri("/" + index + "/_settings").retrieve().body(String.class);
    }

    @Override
    public void close() {
        elasticsearch.stop();
        mysql.stop();
    }

    private void copyCategory(long id) {
        var row = database().sql("SELECT id, name, path, id_path FROM categories WHERE id = ?")
                .param(id)
                .query()
                .singleRow();

        put("categories", row.get("id"), row);
    }

    private void copyLinks(long categoryId) {
        var rows = database().sql("""
                        SELECT l.id, l.category_id, l.title, c.path FROM links l
                        JOIN categories c ON c.id = l.category_id
                        WHERE l.category_id = ? AND l.status = 'approved'""")
                .param(categoryId)
                .query()
                .listOfRows();

        rows.forEach(this::copyLink);
    }

    private void copyLink(Map<String, Object> row) {
        put("links", row.get("id"), Map.of(
                "category", Map.of("path", row.get("path")),
                "category_id", row.get("category_id"),
                "id", row.get("id"),
                "title", row.get("title")));
    }

    private void put(String index, Object id, Map<String, Object> document) {
        write(index, id, document);
        search().refresh(index);
    }

    private String url() {
        return "http://" + elasticsearch.getHttpHostAddress();
    }

    private static String mapping(String index) {
        try (var file = Stores.class.getResourceAsStream("/search/" + index + "-mapping.json")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
