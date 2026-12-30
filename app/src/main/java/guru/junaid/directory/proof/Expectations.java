package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.Change;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class Expectations {

    private static final int TERMS_LIMIT = 65_536;
    private static final String LINKS = "links";
    private static final String CATEGORIES = "categories";

    private final JdbcClient database;
    private final SearchCluster search;

    Expectations(JdbcClient database, SearchCluster search) {
        this.database = database;
        this.search = search;
    }

    Optional<BooleanSupplier> of(Change change) {
        var category = change.categoryId();

        return switch (change.kind()) {
            case LINK_SAVED, LINK_PUBLISHED -> change.rows() == 0 ? Optional.empty() : saved(change);
            case LINK_DELETED, LINK_WITHDRAWN -> change.rows() == 0
                    ? Optional.empty()
                    : Optional.of(() -> search.count(LINKS, ids(change.linkIds())) == 0);
            case LINKS_APPROVED -> change.rows() == 0 ? Optional.empty() : Optional.of(approved(category));
            case CATEGORY_ADDED -> Optional.of(() -> search.count(CATEGORIES, id(category)) == 1);
            case CATEGORY_DELETED -> Optional.of(() -> search.count(CATEGORIES, id(category)) == 0
                    && search.count(LINKS, term("category_id", category)) == 0);
            case CATEGORY_RENAMED, CATEGORY_MOVED -> Optional.of(repathed(category));
        };
    }

    private Optional<BooleanSupplier> saved(Change change) {
        var written = database.sql("""
                        SELECT l.id, c.path, UNIX_TIMESTAMP(l.updated_at) AS updated_at
                        FROM links l
                        JOIN categories c ON c.id = l.category_id
                        WHERE l.id IN (:ids)
                        """)
                .param("ids", change.linkIds())
                .query(Filed.class)
                .list()
                .stream()
                .filter(link -> !link.writtenAt().isAfter(change.committedAt()))
                .<Map<String, ?>>map(Expectations::document)
                .toList();

        if (written.size() < change.linkIds().size()) {
            return Optional.empty();
        }

        return Optional.of(() -> search.count(LINKS, any(written)) == written.size());
    }

    record Filed(long id, String path, BigDecimal updatedAt) {

        Instant writtenAt() {
            return RowVersions.instant(updatedAt);
        }
    }

    private static Map<String, ?> document(Filed link) {
        return all(
                id(link.id()),
                term("updated_at", link.writtenAt().toEpochMilli()),
                term("category.path.keyword", link.path()));
    }

    private BooleanSupplier approved(long categoryId) {
        var expected = database.sql("SELECT COUNT(*) FROM links WHERE category_id = ? AND status = 'approved'")
                .param(categoryId)
                .query(Long.class)
                .single();

        return () -> search.count(LINKS, term("category_id", categoryId)) == expected;
    }

    private BooleanSupplier repathed(long categoryId) {
        var category = database.sql("SELECT path, id_path FROM categories WHERE id = ?")
                .param(categoryId)
                .query(Place.class)
                .single();
        var subtree = database.sql("SELECT id FROM categories WHERE id_path LIKE ?")
                .param(category.idPath() + "%")
                .query(Long.class)
                .list();

        var arrived = all(id(categoryId), term("path.keyword", category.path()));
        var arrivedSubtree = all(prefix("id_path", category.idPath()), under("path.keyword", category));
        var staleLinks = chunks(subtree).stream()
                .map(ids -> stale(ids, category))
                .toList();

        return () -> search.count(CATEGORIES, arrived) == 1
                && search.count(CATEGORIES, arrivedSubtree) == subtree.size()
                && staleLinks.stream().allMatch(query -> search.count(LINKS, query) == 0);
    }

    record Place(String path, String idPath) {}

    private static Map<String, ?> stale(List<Long> categoryIds, Place category) {
        return Map.of("bool", Map.of(
                "filter", List.of(Map.of("terms", Map.of("category_id", categoryIds))),
                "must_not", List.of(under("category.path.keyword", category))));
    }

    private static Map<String, ?> under(String field, Place category) {
        return any(List.of(
                term(field, category.path()),
                prefix(field, category.path() + " › ")));
    }

    static List<List<Long>> chunks(List<Long> ids) {
        return IntStream.iterate(0, start -> start < ids.size(), start -> start + TERMS_LIMIT)
                .mapToObj(start -> ids.subList(start, Math.min(start + TERMS_LIMIT, ids.size())))
                .toList();
    }

    private static Map<String, ?> id(long id) {
        return ids(List.of(id));
    }

    private static Map<String, ?> ids(List<Long> ids) {
        return Map.of("ids", Map.of("values", ids.stream().map(String::valueOf).toList()));
    }

    private static Map<String, ?> term(String field, Object value) {
        return Map.of("term", Map.of(field, value));
    }

    private static Map<String, ?> prefix(String field, String start) {
        return Map.of("prefix", Map.of(field, start));
    }

    private static Map<String, ?> any(List<Map<String, ?>> queries) {
        return Map.of("bool", Map.of("should", queries));
    }

    @SafeVarargs
    private static Map<String, ?> all(Map<String, ?>... queries) {
        return Map.of("bool", Map.of("filter", List.of(queries)));
    }
}
