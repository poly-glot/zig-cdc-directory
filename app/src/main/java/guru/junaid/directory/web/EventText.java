package guru.junaid.directory.web;

import java.util.regex.MatchResult;
import java.util.regex.Pattern;

final class EventText {

    private static final Pattern VECTOR = Pattern.compile("\"embedding\":\\[([^\\]]+)]");

    private EventText() {
    }

    static String shortened(String event) {
        var vectors = VECTOR.matcher(event).results().map(match -> match.group(1)).toList();
        var comparison = vectors.size() == 2 ? comparison(vectors.getFirst(), vectors.getLast()) : "";

        return VECTOR.matcher(event).replaceAll(match -> standIn(match, comparison));
    }

    private static String comparison(String before, String after) {
        return before.equals(after) ? ", unchanged" : ", changed";
    }

    private static String standIn(MatchResult vector, String comparison) {
        var numbers = vector.group(1).split(",").length;

        return "\"embedding\":[" + numbers + " numbers" + comparison + "]";
    }
}
