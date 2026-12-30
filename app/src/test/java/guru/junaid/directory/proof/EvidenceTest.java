package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.Stages;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class EvidenceTest {

    private static final Instant RENAMED = Instant.parse("2026-12-29T14:18:53.440Z");
    private static final RowVersion RENAME = category(900_000_001L, "2026-12-29T14:18:53.439095Z");

    private static final RowVersion FIRST_SAVE = link("2026-12-29T15:18:13.240450Z");
    private static final RowVersion SECOND_SAVE = link("2026-12-29T15:18:13.243015Z");
    private static final RowVersion SHARED_RENAME = category(2, "2026-12-29T15:18:13.244535Z");
    private static final RowVersion LONE_RENAME = category(2, "2026-12-29T15:18:18.573215Z");
    private static final String LONE_RENAME_AT = "2026-12-29T15:18:18";

    private final Evidence rename = settled(afterRename(), RENAME);

    @Test
    void theTransactionHoldsTheRowAndTheEventDerivedFromIt() {
        assertThat(rename.transaction()).extracting(ConnectorLog.Echo::table).containsExactly("categories", "links");
    }

    @Test
    void readCountsToTheFirstEventAndAcknowledgedToTheLast() {
        assertThat(rename.stages(RENAMED, RENAMED.plusMillis(500))).isEqualTo(new Stages(
                Duration.ofMillis(23), Duration.ofNanos(277_730_466), Duration.ofMillis(500)));
    }

    @Test
    void aStageBeforeTheCommitIsNotAMeasurement() {
        var stages = rename.stages(RENAMED.plusSeconds(1), RENAMED.plusSeconds(1).minusMillis(1));

        assertThat(stages).isEqualTo(new Stages(null, null, null));
    }

    @Test
    void aReadWithinTheMillisecondOfTheCommitIsStillMeasured() {
        var committedAt = Instant.parse("2026-12-29T14:18:53.463900Z");

        assertThat(rename.stages(committedAt, null)).isEqualTo(new Stages(Duration.ZERO, null, null));
    }

    @Test
    void aTransactionSearchHasNotShownHasOnlyItsReadTime() {
        assertThat(rename.stages(RENAMED, null)).isEqualTo(new Stages(Duration.ofMillis(23), null, null));
    }

    @Test
    void aTransactionStillArrivingHasNoAcknowledgedTimeAndNoCount() {
        var arriving = Evidence.of(afterRename(), RENAME);

        assertThat(arriving.stages(RENAMED, RENAMED.plusMillis(500)))
                .isEqualTo(new Stages(Duration.ofMillis(23), null, Duration.ofMillis(500)));
        assertThat(arriving.documents(ChangeKind.CATEGORY_RENAMED)).isNull();
    }

    @Test
    void nothingEchoedMeansNothingMeasured() {
        var evidence = settled(ConnectorLog.parse(""), RENAME);

        assertThat(evidence.stages(RENAMED, RENAMED.plusMillis(5))).isEqualTo(new Stages(null, null, null));
        assertThat(evidence.documents(ChangeKind.CATEGORY_RENAMED)).isNull();
        assertThat(evidence.lines()).isEmpty();
    }

    @Test
    void linkDocumentsOfARenameComeFromTheByQueryLine() {
        assertThat(rename.documents(ChangeKind.CATEGORY_RENAMED)).isEqualTo(1);
    }

    @Test
    void aSavedLinkIsCountedByItsEvent() {
        var save = RowVersion.written("links", "id", 900_000_002L, Instant.parse("2026-12-29T14:18:52.309577Z"));
        var log = parse("connector.log", line -> line.startsWith("2026-12-29T14:18:52"));

        assertThat(settled(log, save).documents(ChangeKind.LINK_SAVED)).isEqualTo(1);
    }

    @Test
    void aDeletedCategoryIsFoundByItsDeleteEvent() {
        var log = parse("connector.log", line -> line.startsWith("2026-12-29T14:18:54"));
        var evidence = settled(log, RowVersion.deleted("categories", 900_000_001L));

        assertThat(evidence.transaction()).hasSize(2);
        assertThat(evidence.documents(ChangeKind.CATEGORY_DELETED)).isEqualTo(1);
    }

    @Test
    void aWithdrawnLinkIsFoundByItsDeleteEvent() {
        var withdrawn = RowVersion.written("links", "id", 7, Instant.parse("2026-12-30T11:32:15.060Z")).gone();
        var log = ConnectorLog.parse("""
                2026-12-30T11:32:15.074Z {"op":"d","ts_ms":1798630335070,"source":{"table":"links","gtid":"a:1"},"before":{"id":7,"status":"approved","updated_at":"2026-12-30T11:32:12.328840Z"},"after":null}
                """);

        assertThat(settled(log, withdrawn).documents(ChangeKind.LINK_WITHDRAWN)).isEqualTo(1);
    }

    @Test
    void twoSavesOfOneLinkAreToldApart() {
        var log = parse("overlapping.log", line -> true);

        assertThat(settled(log, FIRST_SAVE).lines()).singleElement().asString().contains("Again first");
        assertThat(settled(log, SECOND_SAVE).lines()).singleElement().asString().contains("Again second");
    }

    @Test
    void aSaveNotYetEchoedDoesNotBorrowTheEarlierOne() {
        var log = parse("overlapping.log", line -> !line.contains("Again second"));

        assertThat(settled(log, SECOND_SAVE).lines()).isEmpty();
    }

    @Test
    void aCountSharedByTwoRenamesBelongsToNeither() {
        var evidence = settled(parse("overlapping.log", line -> !line.startsWith(LONE_RENAME_AT)), SHARED_RENAME);

        assertThat(evidence.transaction()).hasSize(4);
        assertThat(evidence.documents(ChangeKind.CATEGORY_RENAMED)).isNull();
    }

    @Test
    void oneCountCoversEveryCategoryOfALoneRename() {
        assertThat(loneRename("").documents(ChangeKind.CATEGORY_RENAMED)).isEqualTo(3);
    }

    @Test
    void aMissingCountIsNotZero() {
        var log = parse("overlapping.log", line -> line.startsWith(LONE_RENAME_AT) && !line.contains("by_query"));

        assertThat(settled(log, LONE_RENAME).documents(ChangeKind.CATEGORY_RENAMED)).isNull();
    }

    @Test
    void aCountPrintedAfterTheLastEventBelongsToAnotherTransaction() {
        var next = "2026-12-29T15:18:18.798Z elasticsearch by_query op=update index=links docs=7\n";

        assertThat(loneRename(next).documents(ChangeKind.CATEGORY_RENAMED)).isNull();
    }

    @Test
    void aReplayedTransactionHasNoCount() {
        var replayed = Recorded.text("overlapping.log").lines()
                .filter(line -> line.startsWith(LONE_RENAME_AT))
                .collect(Collectors.joining("\n"));

        assertThat(loneRename(replayed).documents(ChangeKind.CATEGORY_RENAMED)).isNull();
    }

    @Test
    void aLineThatCannotBeReadLeavesTheTimesButNoCount() {
        var stages = rename.stages(RENAMED, RENAMED.plusMillis(500));
        var evidence = settled(ConnectorLog.parse(unreadableAt("2026-12-29T14:18:53.5Z")), RENAME);

        assertThat(evidence.stages(RENAMED, RENAMED.plusMillis(500))).isEqualTo(stages);
        assertThat(evidence.documents(ChangeKind.CATEGORY_RENAMED)).isNull();
    }

    @Test
    void aLineThatCannotBeReadAtTheEndLeavesNoAcknowledgedTime() {
        var evidence = settled(ConnectorLog.parse(unreadableAt("2026-12-29T14:18:53.8Z")), RENAME);

        assertThat(evidence.stages(RENAMED, RENAMED.plusMillis(500)))
                .isEqualTo(new Stages(Duration.ofMillis(23), null, Duration.ofMillis(500)));
    }

    @Test
    void atMostFiftyEventsAreShown() {
        var event = Recorded.text("connector.log").lines()
                .filter(line -> line.startsWith("2026-12-29T14:18:52"))
                .findFirst()
                .orElseThrow();
        var log = ConnectorLog.parse(String.join("\n", Collections.nCopies(51, event)));
        var save = RowVersion.written("links", "id", 900_000_002L, Instant.parse("2026-12-29T14:18:52.309577Z"));

        assertThat(settled(log, save).transaction()).hasSize(51);
        assertThat(settled(log, save).lines()).hasSize(50);
    }

    private static String unreadableAt(String moment) {
        var lines = Recorded.text("connector.log").lines()
                .filter(line -> line.startsWith("2026-12-29T14:18:53"))
                .collect(Collectors.joining("\n"));

        return lines + "\n" + moment + " {\"op\":\"u\",\"after\":{\"id\":" + moment + " 1}}";
    }

    private static Evidence loneRename(String more) {
        var lines = Recorded.text("overlapping.log").lines()
                .filter(line -> line.startsWith(LONE_RENAME_AT))
                .collect(Collectors.joining("\n"));

        return settled(ConnectorLog.parse(lines + "\n" + more), LONE_RENAME);
    }

    private static ConnectorLog afterRename() {
        return parse("connector.log", line -> line.startsWith("2026-12-29T14:18:53"));
    }

    private static ConnectorLog parse(String name, Predicate<String> kept) {
        return ConnectorLog.parse(Recorded.text(name).lines().filter(kept).collect(Collectors.joining("\n")));
    }

    private static Evidence settled(ConnectorLog log, RowVersion version) {
        var evidence = Evidence.of(log, version);

        return evidence.settledAfter(evidence);
    }

    private static RowVersion category(long id, String updatedAt) {
        return RowVersion.written("categories", "id", id, Instant.parse(updatedAt));
    }

    private static RowVersion link(String updatedAt) {
        return RowVersion.written("links", "id", 11, Instant.parse(updatedAt));
    }
}
