package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.ConnectorFigures;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SearchCheck;
import guru.junaid.directory.catalog.Stages;
import guru.junaid.directory.catalog.SyncCheck;
import java.time.Duration;
import java.util.List;

class FakeProof implements Proof {

    private volatile boolean silent;
    private volatile boolean measured;
    private volatile boolean unmanaged;
    private volatile RebuildStatus rebuild;

    FakeProof() {
        reset();
    }

    void reset() {
        silent = false;
        measured = false;
        unmanaged = false;
        rebuild = new RebuildStatus(RebuildState.IDLE, true, 0, null, null, null, null);
    }

    void silence() {
        silent = true;
    }

    void measure() {
        measured = true;
    }

    void leaveTheConnectorUnmanaged() {
        unmanaged = true;
    }

    void fail() {
        rebuild = new RebuildStatus(RebuildState.FAILED, false, 1, 2L, null, 3.0, null);
    }

    void advance(long done, long total) {
        rebuild = new RebuildStatus(RebuildState.RUNNING, false, done, total, 50.0, null, null);
    }

    void finish() {
        rebuild = new RebuildStatus(RebuildState.DONE, true, 2, 2L, 1.0, 323.0, new SyncCheck(2, 2, true));
    }

    @Override
    public ChangeReport observe(Change change) {
        if (silent) {
            return new ChangeReport(null, null, null, SearchCheck.NOT_MEASURED, null);
        }

        if (isNeverInSearch(change)) {
            return new ChangeReport(null, new Stages(null, null, null), null, SearchCheck.NOT_MEASURED, connector());
        }

        var documents = change.rows() + 5;
        var stages = new Stages(Duration.ofMillis(1), Duration.ofMillis(61), Duration.ofMillis(90));

        return new ChangeReport(documents, stages, List.of("event line"), SearchCheck.SEEN,
                new ConnectorFigures(3_100_000L, 0.0, 1_000_000L));
    }

    private static boolean isNeverInSearch(Change change) {
        return switch (change.kind()) {
            case LINK_SAVED, LINK_PUBLISHED, LINK_WITHDRAWN, LINK_DELETED, LINKS_APPROVED -> change.rows() == 0;
            case CATEGORY_ADDED, CATEGORY_DELETED, CATEGORY_MOVED, CATEGORY_RENAMED -> false;
        };
    }

    @Override
    public void discardMeasurements() {
        measured = false;
    }

    @Override
    public SyncCheck sync() {
        return measured ? new SyncCheck(2, 2, true) : null;
    }

    @Override
    public ConnectorFigures connector() {
        return measured ? new ConnectorFigures(3_100_000L, 0.0, 1_000_000L) : null;
    }

    @Override
    public void startRebuild() {
        rebuild = new RebuildStatus(RebuildState.RUNNING, false, 1, null, null, null, null);
    }

    @Override
    public boolean canRebuild() {
        return !unmanaged;
    }

    @Override
    public RebuildStatus rebuild() {
        return rebuild;
    }

    @Override
    public RebuildStatus followRebuild() {
        return rebuild;
    }
}
