package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.transport.rest5_client.low_level.Request;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SearchKeyTest {

    private static final String ANSWER = "{\"count\":1}";

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"'', null", "'  ', null", "'abc123\n', ApiKey abc123"})
    void bothClientsSendTheKeyOnlyWhenThereIsOne(String configured, String sent) throws IOException {
        var key = new SearchKey(configured);

        try (var server = new StubServer("application/json", uri -> ANSWER.getBytes(StandardCharsets.UTF_8))) {
            new SearchCluster(server.url(), key).count("links", Map.of());

            var builder = Rest5Client.builder(URI.create(server.url()));
            key.customize(builder);
            try (var client = builder.build()) {
                client.performRequest(new Request("GET", "/links/_count"));
            }

            assertThat(server.authorizations()).containsExactly(String.valueOf(sent), String.valueOf(sent));
        }
    }
}
