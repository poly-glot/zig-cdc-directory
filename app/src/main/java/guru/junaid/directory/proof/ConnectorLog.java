package guru.junaid.directory.proof;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record ConnectorLog(List<Echo> echoes, List<ByQuery> byQueries, List<Instant> unreadable) {

    private static final Pattern BY_QUERY = Pattern.compile("elasticsearch by_query op=(\\w+) index=(\\S+) docs=(\\d+)");

    record Echo(Instant loggedAt, String line, JsonNode event) {

        String table() {
            return event.path("source").path("table").asString("");
        }

        String transaction() {
            return event.path("source").path("gtid").asString("");
        }

        boolean isPredicate() {
            return event.has("where");
        }

        String target() {
            return table() + event.path("where");
        }

        long rowId() {
            var row = event.path("after").isObject() ? event.path("after") : event.path("before");

            return row.path("id").asLong();
        }
    }

    record ByQuery(Instant loggedAt, String index, long documents) {}

    static ConnectorLog parse(String text) {
        var echoes = new ArrayList<Echo>();
        var byQueries = new ArrayList<ByQuery>();
        var unreadable = new ArrayList<Instant>();

        for (var raw : text.split("\n")) {
            var space = raw.indexOf(' ');
            var loggedAt = space < 0 ? null : instant(raw.substring(0, space));
            if (loggedAt == null) {
                continue;
            }

            var line = raw.substring(space + 1);
            if (line.startsWith("{\"op\":")) {
                event(line).ifPresentOrElse(
                        event -> echoes.add(new Echo(loggedAt, line, event)),
                        () -> unreadable.add(loggedAt));
                continue;
            }

            var byQuery = BY_QUERY.matcher(line);
            if (byQuery.find()) {
                byQueries.add(new ByQuery(loggedAt, byQuery.group(2), Long.parseLong(byQuery.group(3))));
            }
        }

        echoes.sort(Comparator.comparing(Echo::loggedAt));

        return new ConnectorLog(echoes, byQueries, unreadable);
    }

    private static Optional<JsonNode> event(String line) {
        try {
            return Optional.of(JsonMapper.shared().readTree(line));
        } catch (JacksonException splitByDocker) {
            return Optional.empty();
        }
    }

    private static Instant instant(String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException notATimestamp) {
            return null;
        }
    }
}
