package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.SearchCheck;
import guru.junaid.directory.catalog.Stages;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OutcomeTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            LINK_SAVED       | 1 | 1 | 90 | SEEN         | 1 link updated  | 1 link updated in 0.09 s.
            LINK_PUBLISHED   | 1 | 1 | 90 | SEEN         | 1 link added    | 1 link added in 0.09 s.
            LINK_WITHDRAWN   | 1 | 1 | 90 | SEEN         | 1 link removed  | 1 link removed in 0.09 s.
            LINK_DELETED     | 1 | 1 | 90 | SEEN         | 1 link deleted  | 1 link deleted in 0.09 s.
            LINKS_APPROVED   | 2 | 7 | 90 | SEEN         | one transaction | 2 links approved in 0.09 s, in one transaction.
            CATEGORY_ADDED   | 0 | 1 | 90 | SEEN         | added           | 1 category added in 0.09 s.
            CATEGORY_DELETED | 4 | 7 | 90 | SEEN         | one transaction | 7 links removed from search in 0.09 s, from one transaction.
            CATEGORY_MOVED   | 4 | 1 | 90 | SEEN         | one transaction | 1 link moved in 0.09 s, from one transaction.
            CATEGORY_RENAMED | 4 | 7 | 90 | SEEN         | one transaction | 7 links renamed in 0.09 s, from one transaction.
            CATEGORY_RENAMED | 4 |   | 90 | SEEN         | one transaction | – links renamed in 0.09 s, from one transaction.
            LINK_SAVED       | 0 |   |    | NOT_MEASURED | Saved in MySQL. | Saved in MySQL.
            LINK_DELETED     | 0 |   |    | NOT_MEASURED | It was pending. | It was pending.
            LINKS_APPROVED   | 0 |   |    | NOT_MEASURED | one transaction | No links were waiting for approval.
            LINK_SAVED       | 1 |   |    | TIMED_OUT    | 1 link updated  | Saved in MySQL. Search had not shown it after 60 s.
            CATEGORY_ADDED   | 0 |   |    | TIMED_OUT    | added           | Saved in MySQL. Search had not shown it after 60 s.
            LINKS_APPROVED   | 2 |   |    | NOT_MEASURED | one transaction | Saved in MySQL. Search could not be checked.
            CATEGORY_RENAMED | 0 |   |    | NOT_MEASURED | one transaction | Saved in MySQL. Search could not be checked.
            LINK_DELETED     | 1 |   |    | SEEN         | 1 link deleted  | Saved in MySQL. Search shows the change, but it could not be timed.
            CATEGORY_MOVED   | 4 |   |    | SEEN         | one transaction | Saved in MySQL. Search shows the change, but it could not be timed.
            """)
    void theSentenceSaysWhatWasMeasured(ChangeKind kind, long rows, Long documents, Long searchable, SearchCheck search,
                                        String phrase, String sentence) {
        var report = report(documents, new Stages(null, null, millis(searchable)), search);

        assertThat(Outcome.of(change(kind, rows), report, phrase, 1L, false).sentence()).isEqualTo(sentence);
    }

    @Test
    void aChangeMadeDuringARebuildSaysSo() {
        var report = report(null, null, SearchCheck.NOT_MEASURED);

        assertThat(Outcome.of(change(ChangeKind.CATEGORY_RENAMED, 4), report, "one transaction", 1L, true).sentence())
                .isEqualTo("Saved in MySQL. The search index is being rebuilt.");
    }

    @Test
    void aChangeSeenButNotTimedKeepsEveryFigureADash() {
        var outcome = Outcome.of(change(ChangeKind.CATEGORY_RENAMED, 4), report(null, null, SearchCheck.SEEN), "one transaction", 1L, false);

        assertThat(List.of(outcome.read(), outcome.acknowledged(), outcome.searchable())).containsOnly("–");
        assertThat(outcome.acknowledgedPercent()).isNull();
        assertThat(outcome.spread()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"50, 100, 50", "1, 100, 20", "99, 100, 70", ", 100, ", "50, , ", "0, 0, "})
    void theAcknowledgedMarkStandsWhereItsTimeFallsButNeverOverItsNeighbours(Long acknowledged, Long searchable, Integer percent) {
        var report = report(1L, new Stages(null, millis(acknowledged), millis(searchable)), SearchCheck.SEEN);

        assertThat(Outcome.of(change(ChangeKind.LINK_SAVED, 1), report, "1 link updated", 1L, false).acknowledgedPercent())
                .isEqualTo(percent);
    }

    @ParameterizedTest
    @CsvSource({
        "CATEGORY_RENAMED, 2, true",
        "CATEGORY_MOVED, 2, true",
        "CATEGORY_DELETED, 2, true",
        "CATEGORY_RENAMED, 1, false",
        "CATEGORY_RENAMED, , false",
        "LINKS_APPROVED, 2, false"
    })
    void onlyACategoryChangeThatReachedSeveralDocumentsSpreads(ChangeKind kind, Long documents, boolean isSpread) {
        var report = report(documents, new Stages(null, null, millis(90L)), SearchCheck.SEEN);

        assertThat(Outcome.of(change(kind, 4), report, "one transaction", 1L, false).spread()).isEqualTo(isSpread);
    }

    private static Change change(ChangeKind kind, long rows) {
        return new Change(kind, Instant.EPOCH, 1, List.of(), rows);
    }

    private static ChangeReport report(Long documents, Stages stages, SearchCheck search) {
        return new ChangeReport(documents, stages, null, search, null);
    }

    private static Duration millis(Long value) {
        return value == null ? null : Duration.ofMillis(value);
    }
}
