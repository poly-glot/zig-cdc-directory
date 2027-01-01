package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.SyncCheck;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;

class ContainerRebuildTest {

    private static final Instant STARTED = Instant.parse("2026-12-29T14:18:15Z");
    private static final String COPYING =
            "2026-12-29T14:18:20Z snapshot table=directory.links rows=10 total=40 seconds=1.0\n";
    private static final String COPIED = COPYING + "2026-12-29T14:18:21Z snapshot done rows=40 seconds=2.0\n";

    private static final SyncCheck IN_SYNC = new SyncCheck(40, 40, true);
    private static final SyncCheck BEHIND = new SyncCheck(41, 40, false);

    private final AtomicReference<Instant> now = new AtomicReference<>(STARTED);
    private final ConnectorContainer connector = mock();
    private final SearchCluster search = mock();
    private final Reconciliation reconciliation = mock();

    @TempDir
    Path state;
    @TempDir
    Path mappings;

    private ContainerRebuild rebuild;

    @BeforeEach
    void aCompleteIndex() throws IOException {
        Files.writeString(state.resolve("gtid_executed"), "1-13");
        Files.writeString(mappings.resolve("categories.json"), "{\"mappings\":{}}");
        Files.writeString(mappings.resolve("links.json"), "{\"mappings\":{}}");

        connectorIs("running", 0);
        when(connector.logs(any())).thenAnswer(copied());
        when(search.exists(anyString())).thenReturn(true);
        when(reconciliation.check()).thenReturn(IN_SYNC);

        rebuild = new ContainerRebuild(connector, search, reconciliation, state, mappings, now::get);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"mappings\":", "{\"settings\":{}}"})
    void aWrongMappingStopsNothing(String mapping) throws IOException {
        Files.writeString(mappings.resolve("links.json"), mapping);

        rebuild.start();

        becomes(RebuildState.FAILED);
        verify(connector, never()).stop();
        verify(search, never()).recreate(anyString(), anyString());
        assertThat(state.resolve("gtid_executed")).exists();

        until(() -> rebuild.status().indexUsable());
        assertThat(rebuild.status().state()).isEqualTo(RebuildState.FAILED);
    }

    @Test
    void anErrorDoesNotLeaveARebuildRunning() {
        doThrow(new StackOverflowError()).when(connector).stop();

        rebuild.start();

        becomes(RebuildState.FAILED);
    }

    @Test
    void aFailureAfterTheStopIsReportedAndLeavesTheConnectorStopped() {
        doThrow(new IllegalStateException("refused")).when(search).recreate(anyString(), anyString());

        rebuild.start();

        becomes(RebuildState.FAILED);
        assertThat(rebuild.status().indexUsable()).isFalse();
        verify(connector, never()).start();
    }

    @Test
    void aRebuildThatEndsReportsWhatItFound() {
        rebuild.start();

        becomes(RebuildState.DONE);
        assertThat(rebuild.status().rowsDone()).isEqualTo(40);
        assertThat(rebuild.status().sync()).isEqualTo(IN_SYNC);
        assertThat(rebuild.begun()).isEqualTo(1);

        var order = inOrder(connector, search, reconciliation);
        order.verify(connector).stop();
        order.verify(connector).start();
        order.verify(search).endBulkLoad("categories,links");
        order.verify(reconciliation).check();
    }

    @Test
    void aRebuildWhoseBulkLoadSettingsStayHasFailedEvenOnceTheyAreGone() {
        doThrow(new IllegalStateException("refused")).when(search).endBulkLoad(anyString());

        rebuild.start();

        becomes(RebuildState.FAILED);
        verify(reconciliation, never()).check();

        doNothing().when(search).endBulkLoad(anyString());

        until(() -> rebuild.status().indexUsable());
        assertThat(rebuild.status().state()).isEqualTo(RebuildState.FAILED);
        assertThat(rebuild.status().rowsDone()).isEqualTo(10);
        assertThat(rebuild.status().seconds()).isEqualTo(2);
    }

    @Test
    void aStepRefusedOnceAfterTheCopyIsTriedAgain() {
        doThrow(new IllegalStateException("refused")).doNothing().when(search).endBulkLoad(anyString());
        when(reconciliation.check()).thenThrow(new IllegalStateException("busy")).thenReturn(IN_SYNC);

        rebuild.start();
        until(() -> rebuild.status().state() != RebuildState.RUNNING);

        assertThat(rebuild.status().state()).isEqualTo(RebuildState.DONE);
        assertThat(rebuild.status().sync()).isEqualTo(IN_SYNC);
    }

    @Test
    void changesMadeDuringTheCopyAreWaitedForBeforeTheCheckIsRecorded() {
        when(reconciliation.check()).thenReturn(BEHIND, IN_SYNC);

        rebuild.start();

        becomes(RebuildState.DONE);
        assertThat(rebuild.status().sync()).isEqualTo(IN_SYNC);
    }

    @Test
    void aDifferenceThatStaysIsRecorded() {
        when(reconciliation.check()).thenAnswer(call -> {
            now.updateAndGet(moment -> moment.plusSeconds(20));
            return BEHIND;
        });

        rebuild.start();

        becomes(RebuildState.DONE);
        assertThat(rebuild.status().sync()).isEqualTo(BEHIND);
        verify(reconciliation, times(2)).check();
    }

    @Test
    void aConnectorDockerRestartedDuringTheSnapshotFailsTheRebuild() {
        when(connector.logs(any())).thenReturn(COPYING);
        when(connector.state()).thenReturn(stateOf("running", 0), stateOf("running", 1));

        rebuild.start();

        becomes(RebuildState.FAILED);
    }

    @Test
    void aConnectorThatDiesDuringTheSnapshotFailsTheRebuildWithWhatIsKnown() {
        when(connector.logs(any())).thenReturn(COPYING);
        when(connector.state()).thenReturn(stateOf("running", 0), stateOf("running", 0), stateOf("exited", 0));

        rebuild.start();

        becomes(RebuildState.FAILED);
        assertThat(rebuild.status().rowsDone()).isEqualTo(10);
        assertThat(rebuild.status().rowsTotal()).isEqualTo(40);
    }

    @Test
    void anApplicationStartedOverACompleteIndexIsIdle() {
        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo(RebuildState.IDLE);
        verify(search).endBulkLoad("categories,links");
    }

    @Test
    void anApplicationThatDoesNotManageTheConnectorTakesTheIndexAsItIs() {
        when(connector.isUnmanaged()).thenReturn(true);

        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo(RebuildState.IDLE);
        assertThat(rebuild.status().indexUsable()).isTrue();
        verify(connector, never()).state();
        verifyNoInteractions(search);
    }

    @Test
    void anApplicationStartedWithTheConnectorStoppedIsNotFinished() {
        connectorIs("exited", 0);

        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo(RebuildState.FAILED);
    }

    @Test
    void anApplicationStartedWithAnIndexMissingIsNotFinished() {
        when(search.exists("links")).thenReturn(false);

        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo(RebuildState.FAILED);
    }

    @Test
    void anApplicationStartedDuringTheSnapshotFollowsItToTheEnd() throws IOException {
        when(connector.logs(STARTED)).thenReturn(COPYING).thenAnswer(copied());
        Files.delete(state.resolve("gtid_executed"));

        rebuild.resume();
        assertThat(rebuild.status().indexUsable()).isFalse();

        becomes(RebuildState.DONE);
        verify(connector, never()).stop();
        verify(search).endBulkLoad("categories,links");
    }

    @Test
    void anIndexSeenToBeCompleteEndsTheFailure() {
        connectorIs("created", 0);
        rebuild.resume();
        assertThat(rebuild.status().state()).isEqualTo(RebuildState.FAILED);

        connectorIs("running", 0);

        becomes(RebuildState.IDLE);
    }

    private void connectorIs(String status, int restarts) {
        when(connector.state()).thenReturn(stateOf(status, restarts));
    }

    private static ConnectorContainer.State stateOf(String status, int restarts) {
        return new ConnectorContainer.State("zigcdc-demo", restarts, STARTED, status);
    }

    private Answer<String> copied() {
        return call -> {
            Files.writeString(state.resolve("gtid_executed"), "1-13");

            return COPIED;
        };
    }

    private void becomes(RebuildState expected) {
        until(() -> rebuild.status().state() == expected);

        assertThat(rebuild.status().state()).isEqualTo(expected);
    }

    private static void until(BooleanSupplier expected) {
        var deadline = Instant.now().plus(Duration.ofSeconds(10));

        while (!expected.getAsBoolean() && Instant.now().isBefore(deadline)) {
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }

        assertThat(expected.getAsBoolean()).isTrue();
    }
}
