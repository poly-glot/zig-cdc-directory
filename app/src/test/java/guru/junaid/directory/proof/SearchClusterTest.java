package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SearchClusterTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"count\":1,\"_shards\":{\"total\":4,\"failed\":1}}",
        "{\"count\":1,\"timed_out\":true,\"_shards\":{\"total\":4,\"failed\":0}}"
    })
    void anAnswerFromPartOfTheIndexIsRefused(String answer) throws IOException {
        try (var server = new StubServer("application/json", uri -> answer.getBytes(StandardCharsets.UTF_8))) {
            var search = new SearchCluster(server.url(), new SearchKey(""));

            assertThatThrownBy(() -> search.count("links", Map.of())).hasMessageContaining("only part of the index");
            assertThatThrownBy(() -> search.search("links", Map.of())).hasMessageContaining("only part of the index");
        }
    }
}
