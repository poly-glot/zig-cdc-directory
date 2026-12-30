package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.ChangeReport;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutcomeTest {

    private static final ChangeReport NOTHING = new ChangeReport(null, null, null, null, null);

    @Test
    void aChangeSearchNeverShowedDoesNotReadAsSuccess() {
        assertThat(sentence(Duration.ofSeconds(61), false))
                .isEqualTo("Saved in MySQL. Search had not shown it after 60 s.");
        assertThat(sentence(Duration.ofSeconds(2), false))
                .isEqualTo("Saved in MySQL. Search could not be checked.");
        assertThat(sentence(Duration.ofSeconds(2), true))
                .isEqualTo("Saved in MySQL. The search index is being rebuilt.");
    }

    private static String sentence(Duration waited, boolean isRebuilding) {
        var change = new Change(ChangeKind.CATEGORY_RENAMED, Instant.EPOCH, 1, List.of(), 4);

        return Outcome.of(change, NOTHING, "one transaction", 1L, waited, isRebuilding).sentence();
    }
}
