package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SyncCheck;
import guru.junaid.directory.mysql.Refusal;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClusterRebuildTest {

    private static final Instant START = Instant.parse("2027-01-01T20:00:00Z");
    private static final Duration INTERVAL = Duration.ofMinutes(10);
    private static final String COPYING = "snapshot table=directory.links rows=10 total=40 seconds=1.0\n";
    private static final String COPIED = "snapshot table=directory.links rows=40 total=40 seconds=60.0\nsnapshot done rows=40 seconds=60.0\n";
    private static final String STREAMING = "info: streaming include=\"directory.links\" server_id=5410\n";
    private static final SyncCheck IN_SYNC = new SyncCheck(40, 40, true);
    private static final SyncCheck BEHIND = new SyncCheck(41, 40, false);

    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final Reconciliation reconciliation = mock();

    private FakeKubernetes cluster;
    private ClusterRebuild rebuild;

    @BeforeEach
    void aConnectorThatStreams() throws IOException {
        cluster = new FakeKubernetes();
        cluster.podServes("", STREAMING);
        when(reconciliation.check()).thenReturn(IN_SYNC);
        rebuild = freshInstance();
    }

    @AfterEach
    void stopTheCluster() {
        cluster.close();
    }

    @Test
    void anIndexNobodyAskedToRebuildIsTakenAsComplete() {
        assertThat(rebuild.status().state()).isEqualTo(RebuildState.IDLE);
        assertThat(rebuild.isPossible()).isTrue();
        assertThat(cluster.changes()).isEmpty();
    }

    @Test
    void theRequestIsWrittenBeforeTheConnectorIsReplaced() {
        rebuild.start();

        assertThat(cluster.changes()).containsExactly("requested", "replaced pod-1");
        assertThat(cluster.requested()).isEqualTo(START.toString());
        assertThat(rebuild.begun()).isEqualTo(1);
        isRunning(rebuild.status());
    }

    @Test
    void theCopyIsFollowedToItsEndAndReportedByEveryLaterInstance() {
        rebuild.start();
        isRunning(rebuild.latest());

        cluster.podIs("{\"running\":{}}", "{\"waiting\":{\"reason\":\"PodInitializing\"}}");
        isRunning(rebuild.latest());

        cluster.podServes(START.toString(), COPYING);
        isRunning(rebuild.latest());
        assertThat(rebuild.status().rowsDone()).isEqualTo(10);
        assertThat(rebuild.status().rowsTotal()).isEqualTo(40);

        cluster.logs(COPYING + COPIED + STREAMING);
        isDone(rebuild.latest());
        isDone(freshInstance().status());
        assertThat(rebuild.latest().seconds()).isEqualTo(60);
        assertThat(rebuild.latest().sync()).isEqualTo(IN_SYNC);
        assertThat(cluster.changes()).containsExactly("requested", "replaced pod-1", "finished");
        verify(reconciliation).check();
    }

    @Test
    void anInstanceThatDiedAfterTheRequestIsCarriedOnByTheNext() {
        cluster.order("requested", START.toString());

        isRunning(freshInstance().status());

        assertThat(cluster.changes()).containsExactly("replaced pod-1");
    }

    @Test
    void aConnectorThatIsLeavingIsLeftToLeave() {
        cluster.order("requested", START.toString());
        cluster.podIsLeaving();

        isRunning(rebuild.latest());

        assertThat(cluster.changes()).isEmpty();
    }

    @Test
    void aConnectorRestartedAfterTheCopyIsDoneWithoutATime() {
        cluster.order("requested", START.toString());
        cluster.podServes(START.toString(), STREAMING);

        isDone(rebuild.latest());
        assertThat(rebuild.latest().seconds()).isNull();
    }

    @Test
    void aSecondRequestJoinsTheRebuildThatIsRunning() {
        rebuild.start();
        cluster.podServes(START.toString(), COPYING);
        now.set(START.plus(INTERVAL).plusSeconds(1));

        rebuild.start();

        assertThat(rebuild.begun()).isEqualTo(1);
        assertThat(cluster.requested()).isEqualTo(START.toString());
    }

    @Test
    void manyRequestsAtOnceStartOneRebuild() {
        var other = freshInstance();

        try (var visitors = Executors.newVirtualThreadPerTaskExecutor()) {
            IntStream.range(0, 20).forEach(visitor -> visitors.submit((visitor % 2 == 0 ? rebuild : other)::start));
        }

        assertThat(cluster.changes()).containsExactly("requested", "replaced pod-1");
    }

    @Test
    void theNextRebuildWaitsForTheIntervalAfterTheLast() {
        finishOne();

        now.set(START.plusSeconds(60).plus(Duration.ofMinutes(3)));
        assertThatThrownBy(rebuild::start)
                .isInstanceOf(Refusal.class)
                .hasMessage("The next rebuild can start in 7 minutes.");
        now.set(START.plusSeconds(60).plus(INTERVAL).minusSeconds(1));
        assertThatThrownBy(freshInstance()::start).hasMessage("The next rebuild can start in 1 minute.");
        assertThat(rebuild.begun()).isEqualTo(1);

        now.set(START.plusSeconds(60).plus(INTERVAL));
        rebuild.start();
        assertThat(rebuild.begun()).isEqualTo(2);
        isRunning(rebuild.status());
        assertThat(cluster.changes()).endsWith("requested", "replaced pod-2");
    }

    @Test
    void aPausedConnectorIsNotStarted() {
        cluster.pause();

        assertThatThrownBy(rebuild::start)
                .hasMessage("The connector is paused, so the search index cannot be rebuilt now.");
        assertThat(cluster.changes()).isEmpty();
        assertThat(rebuild.status().indexUsable()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"waiting\":{\"reason\":\"CrashLoopBackOff\"}}", "{\"waiting\":{\"reason\":\"ErrImagePull\"}}",
        "{\"terminated\":{\"exitCode\":1}}"})
    void aConnectorThatDoesNotStayUpLeavesTheIndexIncompleteUntilItDoes(String state) {
        rebuild.start();
        cluster.podIs("{\"terminated\":{\"exitCode\":0,\"message\":\"" + START + "\"}}", state);
        assertThat(rebuild.latest().state()).isEqualTo(RebuildState.FAILED);
        assertThat(rebuild.status().indexUsable()).isFalse();

        cluster.podIs(state, "{\"waiting\":{\"reason\":\"PodInitializing\"}}");
        assertThat(rebuild.latest().state()).isEqualTo(RebuildState.FAILED);

        cluster.podServes(START.toString(), COPIED);
        isDone(rebuild.latest());
    }

    @Test
    void aCopyThatTakesTooLongHasFailedWithWhatIsKnown() {
        rebuild.start();
        cluster.podServes(START.toString(), COPYING);
        rebuild.latest();
        now.set(START.plus(Duration.ofHours(1)).plusSeconds(1));

        assertThat(rebuild.latest().state()).isEqualTo(RebuildState.FAILED);
        assertThat(rebuild.status().rowsDone()).isEqualTo(10);

        rebuild.start();
        assertThat(rebuild.begun()).isEqualTo(2);
    }

    @Test
    void aDifferenceIsGivenTimeToCloseAndThenRecorded() {
        when(reconciliation.check()).thenReturn(BEHIND);
        rebuild.start();
        cluster.podServes(START.toString(), COPIED);

        isRunning(rebuild.latest());
        now.set(START.plusSeconds(31));
        assertThat(rebuild.latest().sync()).isEqualTo(BEHIND);

        isDone(rebuild.latest());
        verify(reconciliation, times(2)).check();
    }

    @Test
    void aCheckThatFailsIsTriedAgain() {
        when(reconciliation.check()).thenThrow(new IllegalStateException("asleep")).thenReturn(IN_SYNC);
        rebuild.start();
        cluster.podServes(START.toString(), COPIED);

        isRunning(rebuild.latest());
        isDone(rebuild.latest());
    }

    @Test
    void aClusterThatCannotBeReachedNeverTurnsACompleteIndexIntoAnIncompleteOne() {
        rebuild.latest();
        cluster.breakDown();

        assertThat(rebuild.latest().state()).isEqualTo(RebuildState.IDLE);
        assertThatThrownBy(rebuild::start).isInstanceOf(Refusal.class).hasMessageContaining("could not be reached");
    }

    @Test
    void anInstanceThatHasNeverReachedTheClusterDoesNotClaimACompleteIndex() {
        cluster.breakDown();
        assertThat(rebuild.status().indexUsable()).isFalse();
        assertThat(rebuild.status().state()).isEqualTo(RebuildState.FAILED);

        cluster.recover();
        assertThat(rebuild.latest().state()).isEqualTo(RebuildState.IDLE);
    }

    @Test
    void aWrongTokenIsRefused() {
        var stranger = new ConnectorPod(cluster.url(), "another", "", "");

        assertThatThrownBy(stranger::order).hasMessageContaining("401");
    }

    @Test
    void aTokenThatTheClusterRenewsIsReadAgain(@TempDir Path folder) throws IOException {
        var token = Files.writeString(folder.resolve("token"), "expired");
        var connector = new ConnectorPod(cluster.url(), "", token.toString(), "");
        assertThatThrownBy(connector::order).hasMessageContaining("401");

        Files.writeString(token, FakeKubernetes.TOKEN);

        assertThat(connector.order().requested()).isNull();
    }

    private ClusterRebuild freshInstance() {
        return new ClusterRebuild(new ConnectorPod(cluster.url(), FakeKubernetes.TOKEN + "\n", "", ""), reconciliation, INTERVAL, now::get);
    }

    private void finishOne() {
        rebuild.start();
        cluster.podServes(START.toString(), COPIED);
        isDone(rebuild.latest());
    }

    private static void isRunning(RebuildStatus status) {
        assertThat(status.state()).isEqualTo(RebuildState.RUNNING);
        assertThat(status.indexUsable()).isFalse();
    }

    private static void isDone(RebuildStatus status) {
        assertThat(status.state()).isEqualTo(RebuildState.DONE);
        assertThat(status.indexUsable()).isTrue();
    }
}
