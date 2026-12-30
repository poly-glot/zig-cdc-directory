package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class ExpectationsTest {

    @Test
    void aChangeThatNeverReachesSearchIsNotWaitedFor() {
        var expectations = new Expectations(null, null);

        for (var kind : EnumSet.of(ChangeKind.LINK_SAVED, ChangeKind.LINK_DELETED, ChangeKind.LINKS_APPROVED)) {
            assertThat(expectations.of(new Change(kind, Instant.EPOCH, 1, List.of(2L), 0))).isEmpty();
        }
    }

    @Test
    void aLargeSubtreeIsAskedForInPartsElasticsearchAccepts() {
        var ids = LongStream.range(0, 100_000).boxed().toList();

        assertThat(Expectations.chunks(ids)).extracting(List::size).containsExactly(65_536, 34_464);
    }
}
