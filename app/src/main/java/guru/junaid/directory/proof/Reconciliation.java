package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.SyncCheck;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class Reconciliation {

    record Totals(long count, long idSum, long updatedSum) {}

    private static final String LINKS = """
            SELECT COUNT(*) AS count,
                   COALESCE(SUM(id % 1000003), 0) AS id_sum,
                   COALESCE(SUM(FLOOR(UNIX_TIMESTAMP(updated_at) * 1000) % 1000000), 0) AS updated_sum
            FROM links WHERE status = 'approved'""";
    private static final String CATEGORIES = """
            SELECT COUNT(*) AS count,
                   COALESCE(SUM(id % 1000003), 0) AS id_sum,
                   COALESCE(SUM(FLOOR(UNIX_TIMESTAMP(updated_at) * 1000) % 1000000), 0) AS updated_sum
            FROM categories""";
    private static final Map<String, ?> AGGREGATIONS = Map.of(
            "aggs", Map.of(
                    "idSum", sum("doc['id'].value % 1000003"),
                    "updatedSum", sum("doc['updated_at'].value.toInstant().toEpochMilli() % 1000000")),
            "size", 0,
            "track_total_hits", true);

    private final JdbcClient database;
    private final SearchCluster search;

    Reconciliation(JdbcClient database, SearchCluster search) {
        this.database = database;
        this.search = search;
    }

    SyncCheck check() {
        search.refresh("links,categories");

        var mysqlLinks = CompletableFuture.supplyAsync(() -> mysql(LINKS));
        var mysqlCategories = CompletableFuture.supplyAsync(() -> mysql(CATEGORIES));
        var searchLinks = CompletableFuture.supplyAsync(() -> elasticsearch("links"));
        var searchCategories = CompletableFuture.supplyAsync(() -> elasticsearch("categories"));

        var links = mysqlLinks.join();
        var copy = searchLinks.join();
        var match = links.equals(copy) && mysqlCategories.join().equals(searchCategories.join());

        return new SyncCheck(links.count(), copy.count(), match);
    }

    private Totals mysql(String sql) {
        return database.sql(sql).query(Totals.class).single();
    }

    private Totals elasticsearch(String index) {
        var answer = search.search(index, AGGREGATIONS);
        var aggregations = answer.path("aggregations");

        return new Totals(
                answer.path("hits").path("total").path("value").asLong(),
                Math.round(aggregations.path("idSum").path("value").asDouble()),
                Math.round(aggregations.path("updatedSum").path("value").asDouble()));
    }

    private static Map<String, ?> sum(String script) {
        return Map.of("sum", Map.of("script", script));
    }
}
