package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FormatTest {

    private final Format format = new Format();

    @ParameterizedTest
    @CsvSource({
        "https://arts.example/a, https://arts.example/a",
        "HTTPS://Arts.example, HTTPS://Arts.example",
        "ftp://ftp.example/pub/, ftp://ftp.example/pub/",
        "Gopher://gopher.example/, Gopher://gopher.example/",
        "arts.example, https://arts.example",
        "javascript:alert(1), https://javascript:alert(1)",
        "JavaScript://x%0Aalert(1), https://JavaScript://x%0Aalert(1)",
        "'data:text/html,<script>', 'https://data:text/html,<script>'",
        "' javascript:alert(1)', 'https:// javascript:alert(1)'"
    })
    void onlyAKnownSchemeIsKeptInALink(String stored, String href) {
        assertThat(format.href(stored)).isEqualTo(href);
    }

    @ParameterizedTest
    @CsvSource({
        "https://arts.example/, arts.example",
        "HTTP://arts.example/a/, arts.example/a",
        "arts.example, arts.example",
        "ftp://ftp.example/pub/, ftp://ftp.example/pub",
        "gopher://gopher.example/, gopher://gopher.example"
    })
    void anAddressLeavesOutOnlyTheSchemeEveryWebPageHas(String stored, String address) {
        assertThat(format.address(stored)).isEqualTo(address);
    }

    @ParameterizedTest
    @CsvSource({
        "PT1H, an hour",
        "PT2H, 2 hours",
        "PT1M, a minute",
        "PT90M, 90 minutes",
        "PT1S, a second",
        "PT10S, 10 seconds"
    })
    void aDurationIsSpokenInItsLargestWholeUnit(String duration, String spoken) {
        assertThat(format.span(Duration.parse(duration))).isEqualTo(spoken);
    }
}
