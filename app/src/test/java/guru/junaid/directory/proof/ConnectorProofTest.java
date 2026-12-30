package guru.junaid.directory.proof;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.Stages;
import guru.junaid.directory.catalog.SyncCheck;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class ConnectorProofTest {

    private static final SyncCheck IN_SYNC = new SyncCheck(2, 2, true);
    private static final Change DELETED =
            new Change(ChangeKind.CATEGORY_DELETED, Instant.parse("2026-12-29T14:18:54Z"), 900_000_001L, List.of(), 1);
    private static final RowVersion DELETED_ROW = RowVersion.deleted("categories", 900_000_001L);

    private final RowVersions versions = mock();
    private final Expectations expectations = mock();
    private final ConnectorContainer container = mock();
    private final Reconciliation reconciliation = mock();
    private final Rebuild rebuild = mock();
    private final ConnectorProof proof = new ConnectorProof(
            versions, expectations, container, reconciliation, new Telemetry(), rebuild);

    @BeforeEach
    void aWorkingConnector() {
        when(rebuild.isFinished()).thenReturn(true);
        when(versions.claim(any())).thenReturn(Optional.of(DELETED_ROW));
        when(container.logs(any())).thenReturn(Recorded.text("connector.log"));
        when(reconciliation.check()).thenReturn(IN_SYNC);
    }

    @Test
    void theIndexIsNotRefreshedWhileAChangeIsObserved() throws InterruptedException {
        var searching = new CountDownLatch(1);
        var shown = new CountDownLatch(1);
        expect(() -> {
            searching.countDown();
            return awaited(shown);
        });

        var report = CompletableFuture.supplyAsync(() -> proof.observe(DELETED));
        assertThat(searching.await(10, SECONDS)).isTrue();

        assertThat(proof.sync()).isNull();
        verify(reconciliation, never()).check();

        shown.countDown();
        assertThat(report.join().events()).hasSize(2);
        assertThat(proof.sync()).isEqualTo(IN_SYNC);
    }

    @Test
    void aReportDoesNotWaitForTheSyncCheck() {
        var checking = new CountDownLatch(1);
        var answered = new CountDownLatch(1);
        when(reconciliation.check()).thenAnswer(call -> {
            checking.countDown();
            awaited(answered);
            return IN_SYNC;
        });
        expect(() -> true);

        var check = CompletableFuture.supplyAsync(proof::sync);
        awaited(checking);
        var report = proof.observe(DELETED);

        assertThat(report.sync()).isNull();
        assertThat(check).isNotDone();

        answered.countDown();
        assertThat(check.join()).isEqualTo(IN_SYNC);
    }

    @Test
    void severalRequestsShareOneCheckUntilAChangeIsMade() {
        expect(() -> true);

        proof.sync();
        proof.sync();
        verify(reconciliation, times(1)).check();

        proof.observe(DELETED);
        proof.sync();
        verify(reconciliation, times(2)).check();
    }

    @Test
    void aChangeThatCannotBeIdentifiedIsNotMeasured() {
        when(versions.claim(any())).thenReturn(Optional.empty());

        var report = proof.observe(DELETED);

        assertThat(report.stages()).isEqualTo(new Stages(null, null, null));
        verify(expectations, never()).of(any());
    }

    @Test
    void aChangeMadeWhileTheIndexIsIncompleteIsNotMeasured() {
        when(rebuild.isFinished()).thenReturn(false);

        assertThat(proof.observe(DELETED).stages()).isEqualTo(new Stages(null, null, null));
        verify(versions, never()).claim(any());
    }

    private void expect(BooleanSupplier expected) {
        when(expectations.of(any())).thenReturn(Optional.of(expected));
    }

    private static boolean awaited(CountDownLatch latch) {
        try {
            return latch.await(10, SECONDS);
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }
}
