package guru.junaid.directory.catalog;

public interface Proof {
    ChangeReport observe(Change change);
    SyncCheck sync();
    void discardMeasurements();
    ConnectorFigures connector();
    void startRebuild();
    boolean canRebuild();
    RebuildStatus rebuild();
    RebuildStatus followRebuild();
}
