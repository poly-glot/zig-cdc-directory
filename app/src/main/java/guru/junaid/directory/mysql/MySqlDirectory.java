package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.CategoryPage;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.SearchHit;
import guru.junaid.directory.catalog.SearchMode;
import guru.junaid.directory.catalog.SearchPage;
import guru.junaid.directory.catalog.Store;
import guru.junaid.directory.mysql.SubtreeLinks.Kept;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("mysql")
@Transactional(readOnly = true)
public class MySqlDirectory implements Directory {

    public static final int HITS_PER_PAGE = 10;
    public static final int COUNT_LIMIT = 1000;

    private static final String MATCH = "MATCH(l.title, l.description) AGAINST(:text)";

    private final CategoryRepository categories;
    private final SubtreeLinks links;
    private final JdbcClient jdbc;

    MySqlDirectory(CategoryRepository categories, SubtreeLinks links, JdbcClient jdbc) {
        this.categories = categories;
        this.links = links;
        this.jdbc = jdbc;
    }

    @Override
    public Store store() {
        return Store.MYSQL;
    }

    @Override
    public Set<SearchMode> modes() {
        return Set.of(SearchMode.KEYWORD);
    }

    @Override
    public List<Category> topCategories() {
        return toCategories(categories.findByParentIdIsNullOrderByName());
    }

    @Override
    public List<Category> children(long id) {
        return toCategories(categories.findByParentIdOrderByName(id));
    }

    @Override
    public Optional<CategoryPage> category(long id, int page) {
        return categories.findById(id).map(category -> pageOf(category, page));
    }

    @Override
    public SearchPage search(String text, SearchMode mode, Optional<String> top, int page) {
        if (mode != SearchMode.KEYWORD) {
            throw new IllegalArgumentException("MySQL answers keyword search only, not " + mode);
        }

        var total = countMatches(text, top);
        var pages = pagesFor(Math.min(total, COUNT_LIMIT), HITS_PER_PAGE);
        var current = Math.clamp(page, 1, pages);

        return new SearchPage(hits(text, top, current), total, List.of(), current, pages);
    }

    private CategoryPage pageOf(CategoryEntity category, int requested) {
        var approved = links.page(category, Kept.APPROVED, category.getSubtreeCount(), requested);

        return new CategoryPage(category.toCategory(), categories.crumbs(category.ancestorIds()),
                children(category.getId()), approved.links(), approved.number(), approved.pages());
    }

    private long countMatches(String text, Optional<String> top) {
        var sql = "SELECT COUNT(*) FROM (SELECT 1 " + matching(top) + " LIMIT :limit) bounded";

        return statement(sql, text, top)
                .param("limit", COUNT_LIMIT + 1)
                .query(Long.class)
                .single();
    }

    private List<SearchHit> hits(String text, Optional<String> top, int page) {
        var sql = """
                SELECT l.id, l.category_id, l.url, l.title, l.description, l.status, c.path
                FROM (SELECT l.id, %s AS score %s ORDER BY score DESC LIMIT :limit OFFSET :offset) ranked
                JOIN links l ON l.id = ranked.id
                JOIN categories c ON c.id = l.category_id
                ORDER BY ranked.score DESC, l.id
                """.formatted(MATCH, matching(top));

        return statement(sql, text, top)
                .param("limit", HITS_PER_PAGE)
                .param("offset", (page - 1) * HITS_PER_PAGE)
                .query(SubtreeLinks::hit)
                .list();
    }

    private static String matching(Optional<String> top) {
        var join = top.isPresent() ? "JOIN categories f ON f.id = l.category_id AND f.top = :top " : "";

        return "FROM links l " + join + "WHERE " + MATCH + " AND l.status = 'approved'";
    }

    private JdbcClient.StatementSpec statement(String sql, String text, Optional<String> top) {
        Map<String, Object> params = top
                .<Map<String, Object>>map(name -> Map.of("text", text, "top", name))
                .orElseGet(() -> Map.of("text", text));

        return jdbc.sql(sql).params(params);
    }

    private static List<Category> toCategories(List<CategoryEntity> entities) {
        return entities.stream().map(CategoryEntity::toCategory).sorted(Category.BY_NAME).toList();
    }

    public static int pagesFor(long items, int perPage) {
        return (int) Math.max(1, Math.ceilDiv(items, perPage));
    }
}
