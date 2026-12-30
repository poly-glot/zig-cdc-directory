package guru.junaid.directory.catalog;

public record SyncCheck(long mysqlLinks, long elasticsearchLinks, boolean checksumsMatch) {}
