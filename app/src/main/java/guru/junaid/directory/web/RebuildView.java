package guru.junaid.directory.web;

import guru.junaid.directory.catalog.RebuildStatus;
import java.util.Locale;

record RebuildView(String state, boolean indexUsable, long rowsDone, Long rowsTotal, String progress, String sentence,
                   ProofView proof) {

    static RebuildView of(RebuildStatus status) {
        var format = new Format();
        var rate = status.rowsPerSecond() == null ? Format.DASH : format.number(Math.round(status.rowsPerSecond()));
        var progress = format.number(status.rowsDone()) + " of " + format.count(status.rowsTotal())
                + " links · " + rate + " a second";
        var sentence = switch (status.state()) {
            case RUNNING -> "Rebuilding the search index from MySQL";
            case DONE -> format.links(status.rowsDone()) + " rebuilt in " + format.minutes(status.seconds()) + ".";
            case FAILED -> "The rebuild failed. The search index is " + (status.indexUsable() ? "complete again." : "not complete.");
            case IDLE -> "The search index is complete.";
        };
        var proof = ProofView.of(status.sync(), null);
        var state = status.state().name().toLowerCase(Locale.ROOT);

        return new RebuildView(state, status.indexUsable(), status.rowsDone(), status.rowsTotal(), progress, sentence, proof);
    }
}
