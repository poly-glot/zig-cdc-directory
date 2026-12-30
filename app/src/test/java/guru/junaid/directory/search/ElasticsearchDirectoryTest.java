package guru.junaid.directory.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ElasticsearchDirectoryTest {

    @ParameterizedTest
    @CsvSource({"0, 25, 1", "26, 25, 2", "9_975, 25, 399", "10_000, 25, 400", "10_001, 25, 400", "3_000_000, 10, 1000"})
    void pagesEndWithTheTenThousandthLink(String total, int size, int pages) {
        assertThat(ElasticsearchDirectory.pages(Long.parseLong(total.replace("_", "")), size)).isEqualTo(pages);
    }
}
