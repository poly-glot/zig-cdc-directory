package guru.junaid.directory.web;

import guru.junaid.directory.catalog.RebuildStatus;

record RebuildView(String state, long rowsDone, Long rowsTotal, String progress, String sentence, ProofView proof) {

    static boolean isUnfinished(String rebuildState) {
        return "running".equals(rebuildState) || "failed".equals(rebuildState);
    }

    static RebuildView of(RebuildStatus status) {
        var format = new Format();
        var rate = status.rowsPerSecond() == null ? Format.DASH : format.number(Math.round(status.rowsPerSecond()));
        var progress = format.number(status.rowsDone()) + " of " + format.count(status.rowsTotal())
                + " links · " + rate + " a second";
        var sentence = switch (status.state()) {
            case "running" -> "Rebuilding the search index from MySQL";
            case "done" -> format.links(status.rowsDone()) + " rebuilt in " + format.minutes(status.seconds()) + ".";
            case "failed" -> "The rebuild failed.";
            default -> "No rebuild has run.";
        };
        var proof = ProofView.of(isUnfinished(status.state()) ? null : status.sync(), null);

        return new RebuildView(status.state(), status.rowsDone(), status.rowsTotal(), progress, sentence, proof);
    }
}
