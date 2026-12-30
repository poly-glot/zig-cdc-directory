package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.Link;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.SearchHit;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class SubtreeLinks {

    public enum Kept {
        APPROVED(" AND l.status = 'approved'"),
        EVERY_STATUS("");

        private final String condition;

        Kept(String condition) {
            this.condition = condition;
        }
    }

    public record Page(List<SearchHit> links, int number, int pages) {}

    private static final String PLACES = """
            WITH places AS (
                SELECT c.id, c.path, (SELECT COUNT(*) FROM links l WHERE l.category_id = c.id %1$s) AS held
                FROM categories c
                WHERE c.path = :path OR c.path LIKE :below
                HAVING held > 0
                ORDER BY c.path
                LIMIT :end)
            """;
    private static final String COUNT = PLACES + "SELECT LEAST(COALESCE(SUM(held), 0), :end) FROM places";
    private static final String LIST = PLACES + """
            , running AS (
                SELECT id, path, held, SUM(held) OVER (ORDER BY path ROWS UNBOUNDED PRECEDING) AS through
                FROM places),
            numbered AS (
                SELECT l.id, r.path, r.through - r.held + ROW_NUMBER() OVER (PARTITION BY r.id ORDER BY l.id) AS position
                FROM running r
                JOIN links l ON l.category_id = r.id %1$s
                WHERE r.through > :start AND r.through - r.held < :end)
            SELECT l.id, l.category_id, l.url, l.title, l.description, l.status, n.path
            FROM numbered n
            JOIN links l ON l.id = n.id
            WHERE n.position > :start AND n.position <= :end
            ORDER BY n.position
            """;

    private final JdbcClient jdbc;

    SubtreeLinks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long countUpTo(int limit, CategoryEntity category, Kept kept) {
        return statement(COUNT, category, kept)
                .param("end", limit)
                .query(Long.class)
                .single();
    }

    public Page page(CategoryEntity category, Kept kept, long total, int requested) {
        var listed = Math.min(total, Directory.LINKS_LISTED);
        var pages = MySqlDirectory.pagesFor(listed, Directory.LINKS_PER_PAGE);
        var number = Math.clamp(requested, 1, pages);
        var end = number * Directory.LINKS_PER_PAGE;

        var links = statement(LIST, category, kept)
                .param("start", end - Directory.LINKS_PER_PAGE)
                .param("end", end)
                .query(SubtreeLinks::hit)
                .list();

        return new Page(links, number, pages);
    }

    public static String escaped(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    static SearchHit hit(ResultSet row, int index) throws SQLException {
        var status = LinkStatus.valueOf(row.getString("status").toUpperCase(Locale.ROOT));
        var link = new Link(row.getLong("id"), row.getLong("category_id"), row.getString("url"),
                row.getString("title"), row.getString("description"), status);

        return new SearchHit(link, row.getString("path"));
    }

    private JdbcClient.StatementSpec statement(String sql, CategoryEntity category, Kept kept) {
        return jdbc.sql(sql.formatted(kept.condition))
                .param("path", category.getPath())
                .param("below", escaped(category.getPath() + Category.PATH_SEPARATOR) + "%");
    }
}
