package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import guru.junaid.directory.catalog.SyncCheck;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RebuildTest {

    private static final Instant STARTED = Instant.parse("2026-12-29T14:18:15Z");
    private static final String COPYING =
            "2026-12-29T14:18:20Z snapshot table=directory.links rows=10 total=40 seconds=1.0\n";
    private static final String COPIED = COPYING + "2026-12-29T14:18:21Z snapshot done rows=40 seconds=2.0\n";

    private final ConnectorContainer connector = mock();
    private final SearchCluster search = mock();
    private final Reconciliation reconciliation = mock();

    @TempDir
    Path state;
    @TempDir
    Path mappings;

    private Rebuild rebuild;

    @BeforeEach
    void aCompleteIndex() throws IOException {
        Files.writeString(state.resolve("gtid_executed"), "1-13");
        Files.writeString(mappings.resolve("categories.json"), "{\"mappings\":{}}");
        Files.writeString(mappings.resolve("links.json"), "{\"mappings\":{}}");

        connectorIs("running", 0);
        when(connector.logs(any())).thenReturn(COPIED);
        when(search.exists(anyString())).thenReturn(true);
        when(reconciliation.check()).thenReturn(new SyncCheck(40, 40, true));

        rebuild = new Rebuild(connector, search, reconciliation, state, mappings);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"mappings\":", "{\"settings\":{}}"})
    void aWrongMappingStopsNothing(String mapping) throws IOException {
        Files.writeString(mappings.resolve("links.json"), mapping);

        rebuild.start();

        becomes("failed");
        verify(connector, never()).stop();
        verify(search, never()).recreate(anyString(), anyString());
        assertThat(state.resolve("gtid_executed")).exists();
    }

    @Test
    void aFailureAfterTheStopIsReportedAndLeavesTheConnectorStopped() {
        doThrow(new IllegalStateException("refused")).when(search).recreate(anyString(), anyString());

        rebuild.start();

        becomes("failed");
        assertThat(rebuild.isFinished()).isFalse();
        verify(connector, never()).start();
    }

    @Test
    void aRebuildThatEndsReportsWhatItFound() {
        rebuild.start();

        becomes("done");
        assertThat(rebuild.status().rowsDone()).isEqualTo(40);
        assertThat(rebuild.status().sync()).isEqualTo(new SyncCheck(40, 40, true));

        var order = inOrder(connector, search, reconciliation);
        order.verify(connector).stop();
        order.verify(connector).start();
        order.verify(search).endBulkLoad("categories,links");
        order.verify(reconciliation).check();
    }

    @Test
    void aRebuildIsNotDoneWhileTheBulkLoadSettingsStay() {
        doThrow(new IllegalStateException("refused")).when(search).endBulkLoad(anyString());

        rebuild.start();

        becomes("failed");
        verify(reconciliation, never()).check();

        doNothing().when(search).endBulkLoad(anyString());

        becomes("done");
    }

    @Test
    void aConnectorThatDiesDuringTheSnapshotFailsTheRebuildWithWhatIsKnown() {
        when(connector.logs(any())).thenReturn(COPYING);
        when(connector.state()).thenReturn(stateOf("running", 0), stateOf("running", 0), stateOf("exited", 0));

        rebuild.start();

        becomes("failed");
        assertThat(rebuild.status().rowsDone()).isEqualTo(10);
        assertThat(rebuild.status().rowsTotal()).isEqualTo(40);
    }

    @Test
    void anApplicationStartedOverACompleteIndexIsIdle() {
        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo("idle");
        verify(search).endBulkLoad("categories,links");
    }

    @Test
    void anApplicationStartedWithTheConnectorStoppedIsNotFinished() {
        connectorIs("exited", 0);

        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo("failed");
    }

    @Test
    void anApplicationStartedWithAnIndexMissingIsNotFinished() {
        when(search.exists("links")).thenReturn(false);

        rebuild.resume();

        assertThat(rebuild.status().state()).isEqualTo("failed");
    }

    @Test
    void anApplicationStartedDuringTheSnapshotFollowsItToTheEnd() throws IOException {
        Files.delete(state.resolve("gtid_executed"));
        when(connector.logs(STARTED)).thenReturn(COPYING, COPIED);

        rebuild.resume();
        assertThat(rebuild.isFinished()).isFalse();

        becomes("done");
        verify(connector, never()).stop();
        verify(search).endBulkLoad("categories,links");
    }

    @Test
    void anIndexSeenToBeCompleteEndsTheFailure() {
        connectorIs("created", 0);
        rebuild.resume();
        assertThat(rebuild.status().state()).isEqualTo("failed");

        connectorIs("running", 0);

        becomes("idle");
    }

    private void connectorIs(String status, int restarts) {
        when(connector.state()).thenReturn(stateOf(status, restarts));
    }

    private static ConnectorContainer.State stateOf(String status, int restarts) {
        return new ConnectorContainer.State("zigcdc-demo", restarts, STARTED, status);
    }

    private void becomes(String expected) {
        var deadline = Instant.now().plus(Duration.ofSeconds(10));

        while (!expected.equals(rebuild.status().state()) && Instant.now().isBefore(deadline)) {
            Thread.onSpinWait();
        }

        assertThat(rebuild.status().state()).isEqualTo(expected);
    }
}
