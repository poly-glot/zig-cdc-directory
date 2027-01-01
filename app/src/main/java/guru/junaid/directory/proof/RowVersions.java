package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.Change;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class RowVersions {

    private static final String LINKS = "links";
    private static final String CATEGORIES = "categories";

    private final JdbcClient database;
    private final Set<RowVersion> claimed = ConcurrentHashMap.newKeySet();

    RowVersions(JdbcClient database) {
        this.database = database;
    }

    Optional<RowVersion> claim(Change change) {
        var version = switch (change.kind()) {
            case LINK_SAVED, LINK_PUBLISHED -> writtenLink(change);
            case LINK_WITHDRAWN -> writtenLink(change).map(RowVersion::gone);
            case LINKS_APPROVED -> written(LINKS, "category_id", change.categoryId(), change.committedAt());
            case CATEGORY_ADDED, CATEGORY_MOVED, CATEGORY_RENAMED ->
                    written(CATEGORIES, "id", change.categoryId(), change.committedAt());
            case LINK_DELETED -> firstLink(change).map(id -> RowVersion.deleted(LINKS, id));
            case CATEGORY_DELETED -> Optional.of(RowVersion.deleted(CATEGORIES, change.categoryId()));
        };

        return version.filter(claimed::add);
    }

    private static Optional<Long> firstLink(Change change) {
        return change.linkIds().stream().findFirst();
    }

    private Optional<RowVersion> writtenLink(Change change) {
        return firstLink(change).flatMap(id -> written(LINKS, "id", id, change.committedAt()));
    }

    void forget() {
        claimed.clear();
    }

    static Instant instant(BigDecimal epochSeconds) {
        return Instant.ofEpochSecond(0, epochSeconds.movePointRight(9).longValueExact());
    }

    private Optional<RowVersion> written(String table, String column, long value, Instant committedAt) {
        return database.sql("SELECT UNIX_TIMESTAMP(MAX(updated_at)) FROM " + table + " WHERE " + column + " = ?")
                .param(value)
                .query(BigDecimal.class)
                .optional()
                .map(RowVersions::instant)
                .filter(updatedAt -> !updatedAt.isAfter(committedAt))
                .map(updatedAt -> RowVersion.written(table, column, value, updatedAt));
    }
}
