package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.Stages;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

record Evidence(ConnectorLog log, List<ConnectorLog.Echo> transaction, boolean settled) {

    private static final int EVENTS_SHOWN = 50;
    private static final Duration STREAM_SKEW = Duration.ofMillis(100);

    static Evidence of(ConnectorLog log, RowVersion version) {
        var transactions = log.echoes().stream()
                .filter(version::isIn)
                .map(ConnectorLog.Echo::transaction)
                .distinct()
                .toList();
        if (transactions.size() != 1 || transactions.getFirst().isEmpty()) {
            return new Evidence(log, List.of(), false);
        }

        var transaction = transactions.getFirst();
        var events = log.echoes().stream().filter(echo -> transaction.equals(echo.transaction())).toList();

        return new Evidence(log, events, false);
    }

    Evidence settledAfter(Evidence earlier) {
        var unchanged = !transaction.isEmpty() && transaction.size() == earlier.transaction().size();

        return new Evidence(log, transaction, unchanged);
    }

    Stages stages(Instant committedAt, Instant searchableAt) {
        if (transaction.isEmpty()) {
            return new Stages(null, null, null);
        }

        var readAt = Instant.ofEpochMilli(transaction.getFirst().event().path("ts_ms").asLong());
        var read = since(committedAt.truncatedTo(ChronoUnit.MILLIS), readAt);
        if (searchableAt == null) {
            return new Stages(read, null, null);
        }

        var acknowledged = settled && isReadToItsEnd() ? since(committedAt, transaction.getLast().loggedAt()) : null;

        return new Stages(read, acknowledged, since(committedAt, searchableAt));
    }

    static Stages searchAlone(Instant committedAt, Instant searchableAt) {
        var searchable = searchableAt == null ? null : since(committedAt, searchableAt);

        return new Stages(null, null, searchable);
    }

    Long documents(ChangeKind kind) {
        if (!settled || !log.unreadable().isEmpty() || !countsAreItsOwn()) {
            return null;
        }

        var index = kind == ChangeKind.CATEGORY_ADDED ? "categories" : "links";
        var rows = transaction.stream()
                .filter(echo -> !echo.isPredicate() && index.equals(echo.table()))
                .map(ConnectorLog.Echo::rowId)
                .distinct()
                .count();
        var queried = log.byQueries().stream()
                .filter(byQuery -> index.equals(byQuery.index()))
                .mapToLong(ConnectorLog.ByQuery::documents)
                .sum();

        return rows + queried;
    }

    List<String> lines() {
        return transaction.stream().limit(EVENTS_SHOWN).map(ConnectorLog.Echo::line).toList();
    }

    private boolean isReadToItsEnd() {
        var last = transaction.getLast().loggedAt();

        return log.unreadable().stream().noneMatch(loggedAt -> loggedAt.isAfter(last));
    }

    private boolean countsAreItsOwn() {
        var counts = log.byQueries();
        var predicates = log.echoes().stream().filter(ConnectorLog.Echo::isPredicate).toList();
        if (counts.isEmpty() != predicates.isEmpty() || counts.size() > predicates.size()) {
            return false;
        }

        var own = transaction.getFirst().transaction();
        var isShared = predicates.stream().anyMatch(predicate -> !own.equals(predicate.transaction()));
        var isReplayed = predicates.stream().map(ConnectorLog.Echo::target).distinct().count() < predicates.size();
        if (isShared || isReplayed) {
            return false;
        }

        var end = transaction.getLast().loggedAt().plus(STREAM_SKEW);

        return counts.stream().noneMatch(count -> count.loggedAt().isAfter(end));
    }

    private static Duration since(Instant start, Instant moment) {
        var elapsed = Duration.between(start, moment);

        return elapsed.isNegative() ? null : elapsed;
    }
}
