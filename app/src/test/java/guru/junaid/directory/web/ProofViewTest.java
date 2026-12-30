package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.SyncCheck;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ProofViewTest {

    @ParameterizedTest
    @CsvSource({
        "1, 2, true, 1 link, 2 links, Checksums match, false",
        "2, 2, false, 2 links, 2 links, Checksums differ, false",
        "1, 2, false, 1 link, 2 links, Checksums differ, false",
        "2, 2, true, 2 links, 2 links, Checksums match, true"
    })
    void bothSidesAgreeOnlyWhenTheirCountsAndTheirChecksumsDo(
            long inMySql, long inElasticsearch, boolean isMatch,
            String mysql, String elasticsearch, String checksums, boolean isInSync) {
        assertThat(ProofView.of(new SyncCheck(inMySql, inElasticsearch, isMatch), null))
                .isEqualTo(new ProofView(mysql, elasticsearch, checksums, isInSync, "–", "–", "–"));
    }
}
