package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.ConnectorFigures;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.Stages;
import guru.junaid.directory.catalog.SyncCheck;
import java.time.Duration;
import java.util.List;

class FakeProof implements Proof {

    private boolean silent;
    private boolean measured;
    private RebuildStatus rebuild;

    FakeProof() {
        reset();
    }

    void reset() {
        silent = false;
        measured = false;
        rebuild = new RebuildStatus("idle", 0, null, null, null, null);
    }

    void silence() {
        silent = true;
    }

    void measure() {
        measured = true;
    }

    void fail() {
        rebuild = new RebuildStatus("failed", 1, 2L, null, 3.0, null);
    }

    void finish() {
        rebuild = new RebuildStatus("done", 2, 2L, 1.0, 323.0, new SyncCheck(2, 2, true));
    }

    @Override
    public ChangeReport observe(Change change) {
        if (silent) {
            return new ChangeReport(null, null, null, null, null);
        }

        var documents = change.rows() == 0 ? 0 : Math.max(change.rows(), 4);
        var stages = new Stages(Duration.ofMillis(1), Duration.ofMillis(61), Duration.ofMillis(90));

        return new ChangeReport(documents, stages, List.of("event line"), new SyncCheck(2, 2, true),
                new ConnectorFigures(3_100_000L, 0.0, 1_000_000L));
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
        rebuild = new RebuildStatus("running", 1, null, null, null, null);
    }

    @Override
    public RebuildStatus rebuild() {
        return rebuild;
    }
}
