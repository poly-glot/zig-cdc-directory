package guru.junaid.directory.web;

import static guru.junaid.directory.mysql.MySqlFixture.seed;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(classes = WebIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ErrorPagesIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    FakeElasticsearch elasticsearch;

    @Autowired
    FakeProof proof;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void reset() {
        seed(jdbc);
        elasticsearch.reset();
        proof.reset();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/category/1", "/search?q=slide"})
    void aStoreThatCannotAnswerIsNamedAndTheOtherCanBeChosen(String address) throws Exception {
        elasticsearch.disconnect();

        var failed = open(address, "elasticsearch");

        assertThat(failed.statusCode()).isEqualTo(500);
        assertThat(failed.body())
                .contains(">Elasticsearch could not answer</h1>", "switch to MySQL at the top of this page.",
                        "value=\"mysql\" aria-pressed=\"false\"", "value=\"elasticsearch\" aria-pressed=\"true\"",
                        "class=\"control strip__details\"")
                .doesNotContain("Connection refused", "answered in");
        assertThat(open(address, "mysql").body()).contains("MySQL answered in");
    }

    @Test
    void theStoreThatFailedIsNamedEvenWhenMySqlHasTakenOverSince() throws Exception {
        elasticsearch.disconnect();
        elasticsearch.whenAsked(proof::startRebuild);

        assertThat(open("/", "elasticsearch").body()).contains(">Elasticsearch could not answer</h1>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/category/999", "/nowhere"})
    void anAddressWithNothingBehindItIsPageNotFoundOnBothStores(String address) throws Exception {
        for (var store : new String[] {"mysql", "elasticsearch"}) {
            var missing = open(address, store);

            assertThat(missing.statusCode()).isEqualTo(404);
            assertThat(missing.body())
                    .contains(">Page not found</h1>", "value=\"" + store + "\" aria-pressed=\"true\"")
                    .doesNotContain("could not");
        }
    }

    @Test
    void anAddressThatMakesNoSenseBlamesNoStore() throws Exception {
        var refused = open("/category/music", "elasticsearch");

        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat(refused.body()).contains(">This page could not be shown</h1>").doesNotContain("could not answer");
    }

    private HttpResponse<String> open(String address, String store) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + address))
                .header("Accept", "text/html")
                .header("Cookie", "__session=" + store)
                .build();

        try (var browser = HttpClient.newHttpClient()) {
            return browser.send(request, BodyHandlers.ofString());
        }
    }
}
