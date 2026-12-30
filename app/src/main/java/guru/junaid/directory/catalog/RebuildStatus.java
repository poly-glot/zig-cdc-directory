package guru.junaid.directory.catalog;

public record RebuildStatus(RebuildState state, boolean indexUsable, long rowsDone, Long rowsTotal,
                            Double rowsPerSecond, Double seconds, SyncCheck sync) {}
