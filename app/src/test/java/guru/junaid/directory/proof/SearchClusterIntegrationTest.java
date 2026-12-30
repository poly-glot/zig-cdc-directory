package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SearchClusterIntegrationTest {

    private static final Map<String, ?> EVERYTHING = Map.of("match_all", Map.of());
    private static final String BULK_LOAD = """
            {"settings": {"refresh_interval": "-1"}}""";
    private static final Stores STORES = new Stores();

    @BeforeAll
    static void start() {
        STORES.startSearch();
    }

    @AfterAll
    static void stop() {
        STORES.close();
    }

    @Test
    void anIndexMadeForABulkLoadRefreshesByItselfOnlyAfterTheLoad() {
        var search = STORES.search();
        search.recreate("links", BULK_LOAD);
        STORES.write("links", 1, Map.of("id", 1));
        assertThat(search.count("links", EVERYTHING)).isZero();
        assertThat(STORES.settings("links")).contains("refresh_interval");

        search.endBulkLoad("links");

        assertThat(search.count("links", EVERYTHING)).isEqualTo(1);
        assertThat(STORES.settings("links")).doesNotContain("refresh_interval");
    }
}
