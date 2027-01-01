package guru.junaid.directory.proof;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SearchCheck;
import guru.junaid.directory.catalog.Stages;
import guru.junaid.directory.catalog.SyncCheck;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@Timeout(30)
class ConnectorProofTest {

    private static final SyncCheck IN_SYNC = new SyncCheck(2, 2, true);
    private static final Change DELETED =
            new Change(ChangeKind.CATEGORY_DELETED, Instant.parse("2026-12-29T14:18:54Z"), 900_000_001L, List.of(), 1);
    private static final Stages UNKNOWN = new Stages(null, null, null);
    private static final RowVersion DELETED_ROW = RowVersion.deleted("categories", 900_000_001L);

    private final AtomicReference<Instant> now = new AtomicReference<>(DELETED.committedAt());
    private final RowVersions versions = mock();
    private final Expectations expectations = mock();
    private final ConnectorContainer container = mock();
    private final Reconciliation reconciliation = mock();
    private final Rebuild rebuild = mock();
    private final ConnectorProof proof = new ConnectorProof(
            versions, expectations, container, reconciliation, new Telemetry(), rebuild, now::get);

    @BeforeEach
    void aWorkingConnector() {
        indexIsUsable(true);
        when(versions.claim(any())).thenReturn(Optional.of(DELETED_ROW));
        when(container.logs(any())).thenReturn(afterTheDelete());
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
        proof.observe(DELETED);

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
    void anUnmanagedConnectorIsNeverAskedOfDockerAndSearchStillTimesTheChange() {
        when(container.isUnmanaged()).thenReturn(true);
        when(container.memoryBytes()).thenReturn(null);
        when(container.binaryBytes()).thenReturn(null);
        expect(() -> {
            pass(Duration.ofMillis(500));
            return true;
        });

        var report = proof.observe(DELETED);

        assertThat(report.search()).isEqualTo(SearchCheck.SEEN);
        assertThat(report.stages()).isEqualTo(new Stages(null, null, Duration.ofMillis(500)));
        assertThat(report.events()).isNull();
        assertThat(report.connector()).isNull();
        assertThat(proof.canRebuild()).isFalse();
        verify(container, never()).logs(any());
    }

    @Test
    void anUnmanagedChangeSearchNeverShowsHasNoTime() {
        when(container.isUnmanaged()).thenReturn(true);
        expect(() -> {
            pass(Duration.ofSeconds(61));
            return false;
        });

        var report = proof.observe(DELETED);

        assertThat(report.search()).isEqualTo(SearchCheck.TIMED_OUT);
        assertThat(report.stages()).isEqualTo(UNKNOWN);
    }

    @Test
    void aChangeThatCannotBeIdentifiedIsNotMeasured() {
        when(versions.claim(any())).thenReturn(Optional.empty());

        var report = proof.observe(DELETED);

        assertThat(report.stages()).isEqualTo(UNKNOWN);
        assertThat(report.search()).isEqualTo(SearchCheck.NOT_MEASURED);
        verify(expectations, never()).of(any());
    }

    @Test
    void aChangeMadeWhileTheIndexIsIncompleteIsNotMeasured() {
        indexIsUsable(false);

        assertThat(proof.observe(DELETED).stages()).isEqualTo(UNKNOWN);
        verify(versions, never()).claim(any());
    }

    @Test
    void aChangeSearchShowedIsReportedWithEveryFigure() {
        expect(() -> {
            pass(Duration.ofMillis(500));
            return true;
        });

        var report = proof.observe(DELETED);

        assertThat(report.stages()).isEqualTo(
                new Stages(Duration.ofMillis(291), Duration.ofNanos(446_559_217), Duration.ofMillis(500)));
        assertThat(report.documents()).isEqualTo(1);
        assertThat(report.search()).isEqualTo(SearchCheck.SEEN);
    }

    @Test
    void aChangeSearchNeverShowedHasOnlyItsReadTime() {
        expect(() -> {
            pass(Duration.ofSeconds(61));
            return false;
        });

        var report = proof.observe(DELETED);

        assertThat(report.stages()).isEqualTo(new Stages(Duration.ofMillis(291), null, null));
        assertThat(report.documents()).isNull();
        assertThat(report.search()).isEqualTo(SearchCheck.TIMED_OUT);
    }

    @Test
    void aSearchThatFailsOnceIsAskedAgain() {
        var hasFailed = new AtomicBoolean();
        expect(() -> {
            if (hasFailed.compareAndSet(false, true)) {
                throw new IllegalStateException("one shard is away");
            }
            return true;
        });

        assertThat(proof.observe(DELETED).search()).isEqualTo(SearchCheck.SEEN);
    }

    @Test
    void aSearchThatNeverAnsweredIsNotATimeout() {
        expect(() -> {
            pass(Duration.ofSeconds(20));
            throw new IllegalStateException("search is away");
        });

        assertThat(proof.observe(DELETED).search()).isEqualTo(SearchCheck.NOT_MEASURED);
    }

    @Test
    void whatSearchShowedIsKeptWhenTheLogCannotBeRead() {
        when(container.logs(any())).thenThrow(new IllegalStateException("docker is away"));
        expect(() -> true);

        var report = proof.observe(DELETED);

        assertThat(report.stages()).isEqualTo(UNKNOWN);
        assertThat(report.search()).isEqualTo(SearchCheck.SEEN);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailedMeasurementIsLoggedWithWhereItFailed(CapturedOutput output) {
        when(container.memoryBytes()).thenThrow(new IllegalStateException("docker is away"));

        proof.connector();

        assertThat(output).contains("docker is away", "at " + ConnectorProof.class.getName());
    }

    @Test
    void anEmptyIndexMadeByARebuildDoesNotCountAsADeletionSeen() {
        expect(() -> {
            when(rebuild.begun()).thenReturn(1);
            return true;
        });

        var report = proof.observe(DELETED);

        assertThat(report.search()).isEqualTo(SearchCheck.NOT_MEASURED);
        assertThat(report.stages()).isEqualTo(UNKNOWN);
        assertThat(report.documents()).isNull();
    }

    @Test
    void theWaitEndsWhenARebuildBegins() {
        var asked = new AtomicBoolean();
        expect(() -> {
            assertThat(asked.getAndSet(true)).isFalse();
            when(rebuild.begun()).thenReturn(1);
            return false;
        });

        assertThat(proof.observe(DELETED).search()).isEqualTo(SearchCheck.NOT_MEASURED);
    }

    @Test
    void aCheckIsKeptForFiveSeconds() {
        proof.sync();

        pass(Duration.ofSeconds(5));
        proof.sync();
        verify(reconciliation, times(1)).check();

        pass(Duration.ofMillis(1));
        proof.sync();
        verify(reconciliation, times(2)).check();
    }

    @Test
    void aCheckThatBrokeIsMadeAgain() {
        when(reconciliation.check()).thenThrow(new StackOverflowError()).thenReturn(IN_SYNC);

        assertThatThrownBy(proof::sync).hasCauseInstanceOf(StackOverflowError.class);
        assertThat(proof.sync()).isEqualTo(IN_SYNC);
    }

    @Test
    void theCheckRunsOnAVirtualThread() {
        var isVirtual = new AtomicBoolean();
        when(reconciliation.check()).thenAnswer(call -> {
            isVirtual.set(Thread.currentThread().isVirtual());
            return IN_SYNC;
        });

        proof.sync();

        assertThat(isVirtual).isTrue();
    }

    private void indexIsUsable(boolean isUsable) {
        when(rebuild.status()).thenReturn(new RebuildStatus(RebuildState.FAILED, isUsable, 0, null, null, null, null));
    }

    private void pass(Duration time) {
        now.updateAndGet(moment -> moment.plus(time));
    }

    private static String afterTheDelete() {
        return Recorded.text("connector.log").lines()
                .filter(line -> line.startsWith("2026-12-29T14:18:54"))
                .collect(Collectors.joining("\n"));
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
