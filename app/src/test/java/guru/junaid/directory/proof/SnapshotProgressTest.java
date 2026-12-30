package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SnapshotProgressTest {

    private static final String RUNNING = """
            2026-12-29T14:18:15.615781296Z snapshot table=directory.categories rows=630000 total=628001 seconds=20.0
            2026-12-29T14:18:20.619977837Z snapshot table=directory.links rows=100000 total=2990000 seconds=30.0
            """;

    @Test
    void countsLinksAndRatesThemFromWhenTheCategoriesEnded() {
        assertThat(SnapshotProgress.parse(RUNNING))
                .isEqualTo(new SnapshotProgress(100_000, 2_990_000L, 10_000.0, 30.0, false));
    }

    @Test
    void theDoneLineEndsTheSnapshot() {
        var progress = SnapshotProgress.parse(RUNNING
                + "2026-12-29T14:18:30.657132004Z snapshot done rows=730000 seconds=40.5\n");

        assertThat(progress.done()).isTrue();
        assertThat(progress.seconds()).isEqualTo(40.5);
    }

    @Test
    void anUnknownTotalStaysUnknown() {
        var progress = SnapshotProgress.parse("snapshot table=directory.links rows=0 total=- seconds=0.0");

        assertThat(progress).isEqualTo(new SnapshotProgress(0, null, null, 0.0, false));
    }
}
