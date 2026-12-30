package guru.junaid.directory.web;

import guru.junaid.directory.catalog.ConnectorFigures;
import guru.junaid.directory.catalog.SyncCheck;

record ProofView(String mysql, String elasticsearch, String checksums, Boolean inSync,
                 String memory, String behind, String binary) {

    static ProofView of(SyncCheck sync, ConnectorFigures connector) {
        var format = new Format();
        var figures = connector == null ? new ConnectorFigures(null, null, null) : connector;
        var memory = format.megabytes(figures.memoryBytes());
        var behind = format.behind(figures.behindSeconds());
        var binary = format.megabytes(figures.binaryBytes());

        if (sync == null) {
            return new ProofView(Format.DASH, Format.DASH, "Checksums " + Format.DASH, null, memory, behind, binary);
        }

        var inSync = sync.checksumsMatch() && sync.mysqlLinks() == sync.elasticsearchLinks();

        return new ProofView(format.links(sync.mysqlLinks()), format.links(sync.elasticsearchLinks()),
                sync.checksumsMatch() ? "Checksums match" : "Checksums differ", inSync, memory, behind, binary);
    }
}
