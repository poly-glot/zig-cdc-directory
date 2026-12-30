package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.SearchCheck;
import guru.junaid.directory.catalog.Stages;
import java.time.Duration;
import java.util.List;

record Outcome(String sentence, boolean spread, String read, String acknowledged, String searchable,
               Integer acknowledgedPercent, List<String> events, ProofView proof, Long select) {

    private static final Duration SEARCH_PATIENCE = Duration.ofSeconds(60);

    static Outcome of(Change change, ChangeReport report, String phrase, Long select, boolean isRebuilding) {
        var format = new Format();
        var stages = report.stages() == null ? new Stages(null, null, null) : report.stages();
        var events = report.events() == null ? List.<String>of()
                : report.events().stream().map(EventText::shortened).toList();

        var isTimed = report.search() == SearchCheck.SEEN && stages.searchable() != null;

        return new Outcome(
                expectsSearch(change) && !isTimed
                        ? untimed(report.search(), isRebuilding)
                        : sentence(change, report.documents(), stages.searchable(), phrase),
                spreads(change, report.documents()),
                format.milliseconds(stages.read()),
                format.milliseconds(stages.acknowledged()),
                format.milliseconds(stages.searchable()),
                percent(stages.acknowledged(), stages.searchable()),
                events,
                ProofView.of(null, report.connector()),
                select);
    }

    private static boolean expectsSearch(Change change) {
        return switch (change.kind()) {
            case LINK_SAVED, LINK_PUBLISHED, LINK_WITHDRAWN, LINK_DELETED, LINKS_APPROVED -> change.rows() > 0;
            case CATEGORY_ADDED, CATEGORY_DELETED, CATEGORY_MOVED, CATEGORY_RENAMED -> true;
        };
    }

    private static String untimed(SearchCheck search, boolean isRebuilding) {
        if (search == SearchCheck.SEEN) {
            return "Saved in MySQL. Search shows the change, but it could not be timed.";
        }

        if (isRebuilding) {
            return "Saved in MySQL. The search index is being rebuilt.";
        }

        if (search != SearchCheck.TIMED_OUT) {
            return "Saved in MySQL. Search could not be checked.";
        }

        return "Saved in MySQL. Search had not shown it after " + SEARCH_PATIENCE.toSeconds() + " s.";
    }

    private static String sentence(Change change, Long documents, Duration searchable, String phrase) {
        var format = new Format();
        var time = format.seconds(searchable);
        var moved = format.count(documents) + (Long.valueOf(1).equals(documents) ? " link" : " links");

        return switch (change.kind()) {
            case CATEGORY_RENAMED -> moved + " renamed in " + time + ", from " + phrase + ".";
            case CATEGORY_MOVED -> moved + " moved in " + time + ", from " + phrase + ".";
            case CATEGORY_ADDED -> "1 category added in " + time + ".";
            case CATEGORY_DELETED -> moved + " removed from search in " + time + ", from " + phrase + ".";
            case LINKS_APPROVED -> change.rows() == 0
                    ? "No links were waiting for approval."
                    : format.links(change.rows()) + " approved in " + time + ", in one transaction.";
            case LINK_SAVED, LINK_PUBLISHED, LINK_WITHDRAWN, LINK_DELETED -> change.rows() == 0
                    ? phrase
                    : phrase + " in " + time + ".";
        };
    }

    private static boolean spreads(Change change, Long documents) {
        return switch (change.kind()) {
            case CATEGORY_RENAMED, CATEGORY_MOVED, CATEGORY_DELETED -> documents != null && documents > 1;
            default -> false;
        };
    }

    private static Integer percent(Duration part, Duration whole) {
        if (part == null || whole == null || whole.isZero()) {
            return null;
        }

        return Math.clamp(part.toNanos() * 100 / whole.toNanos(), 20, 70);
    }
}
