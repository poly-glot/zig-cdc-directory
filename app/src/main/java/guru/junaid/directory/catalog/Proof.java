package guru.junaid.directory.catalog;

public interface Proof {
    ChangeReport observe(Change change);
    SyncCheck sync();
    ConnectorFigures connector();
    void startRebuild();
    RebuildStatus rebuild();
}
