package guru.junaid.directory.mysql;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

@Component
class DemoBaseline {

    static final int BATCH = 10_000;

    private static final String EXTRA = "SELECT l.id FROM %1$s l LEFT JOIN %1$s_baseline b ON b.id = l.id WHERE b.id IS NULL";
    private static final String MISSING = "SELECT b.id FROM %1$s_baseline b LEFT JOIN %1$s l ON l.id = b.id WHERE l.id IS NULL";
    private static final String DIFFERENT =
            "SELECT l.id FROM %1$s l JOIN %1$s_baseline b ON b.id = l.id WHERE l.updated_at <> b.updated_at";
    private static final String ON_ANOTHER_PATH = """
            SELECT l.id FROM categories_baseline b
            JOIN categories l ON l.path = b.path
            WHERE l.id <> b.id
            """;

    private static final String DELETE = "DELETE FROM %s WHERE id IN (:ids)";
    private static final String INSERT = "INSERT INTO %1$s SELECT * FROM %1$s_baseline WHERE id IN (:ids)";
    private static final String PARK = "UPDATE categories SET path = CONCAT('›', id) WHERE id IN (:ids)";
    private static final String REWRITE_CATEGORIES = """
            UPDATE categories l JOIN categories_baseline b ON b.id = l.id
            SET l.parent_id = b.parent_id, l.name = b.name, l.slug = b.slug, l.path = b.path, l.id_path = b.id_path,
                l.top = b.top, l.link_count = b.link_count, l.subtree_count = b.subtree_count,
                l.created_at = b.created_at, l.updated_at = b.updated_at
            WHERE l.id IN (:ids)
            """;
    private static final String REWRITE_LINKS = """
            UPDATE links l JOIN links_baseline b ON b.id = l.id
            SET l.category_id = b.category_id, l.url = b.url, l.title = b.title, l.description = b.description,
                l.status = b.status, l.embedding = b.embedding, l.created_at = b.created_at,
                l.updated_at = b.updated_at
            WHERE l.id IN (:ids)
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate connections;

    DemoBaseline(JdbcClient jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.connections = new JdbcTemplate(dataSource);
    }

    boolean isTaken() {
        try {
            return jdbc.sql("""
                            SELECT COUNT(*) FROM demo_state
                            WHERE EXISTS (SELECT 1 FROM categories_baseline) AND EXISTS (SELECT 1 FROM links_baseline)
                            """)
                    .query(Long.class)
                    .single() == 1;
        } catch (BadSqlGrammarException missingTable) {
            return false;
        }
    }

    Optional<Instant> firstChange() {
        var seconds = jdbc.sql("SELECT COALESCE(UNIX_TIMESTAMP(first_change_at), 0) FROM demo_state")
                .query(BigDecimal.class)
                .single();

        return Optional.of(seconds)
                .filter(value -> value.signum() > 0)
                .map(CatalogAdmin::instant);
    }

    void markChanged() {
        jdbc.sql("UPDATE demo_state SET first_change_at = NOW(6) WHERE first_change_at IS NULL").update();
    }

    void markRestored() {
        jdbc.sql("UPDATE demo_state SET first_change_at = NULL").update();
    }

    long restore() {
        return connections.execute((ConnectionCallback<Long>) connection -> {
            var session = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            session.sql("SET foreign_key_checks = 0").update();

            try {
                return restore(session);
            } finally {
                session.sql("SET foreign_key_checks = 1").update();
            }
        });
    }

    private static long restore(JdbcClient session) {
        var rows = apply(session, EXTRA.formatted("links"), DELETE.formatted("links"));

        apply(session, ON_ANOTHER_PATH, PARK);
        rows += apply(session, MISSING.formatted("categories"), INSERT.formatted("categories"));
        rows += apply(session, DIFFERENT.formatted("categories"), REWRITE_CATEGORIES);
        rows += apply(session, MISSING.formatted("links"), INSERT.formatted("links"));
        rows += apply(session, DIFFERENT.formatted("links"), REWRITE_LINKS);
        rows += apply(session, EXTRA.formatted("categories"), DELETE.formatted("categories"));

        return rows;
    }

    private static long apply(JdbcClient session, String select, String change) {
        List<Long> ids = session.sql(select).query(Long.class).list();
        long rows = 0;

        for (var start = 0; start < ids.size(); start += BATCH) {
            var batch = ids.subList(start, Math.min(start + BATCH, ids.size()));
            rows += session.sql(change).param("ids", batch).update();
        }

        return rows;
    }
}
