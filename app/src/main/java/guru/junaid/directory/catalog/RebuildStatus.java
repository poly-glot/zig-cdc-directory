package guru.junaid.directory.catalog;

public record RebuildStatus(String state, long rowsDone, Long rowsTotal, Double rowsPerSecond, Double seconds, SyncCheck sync) {}
