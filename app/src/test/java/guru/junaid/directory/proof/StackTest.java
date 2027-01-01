package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.RebuildState;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@EnabledIfEnvironmentVariable(named = "STACK_TEST", matches = "1")
class StackTest {

    private static final long PARENT = 900_000_003L;
    private static final long REBUILD_LINKS_LIMIT = 100_000;
    private static final String CONNECTOR = System.getenv().getOrDefault("CONNECTOR_CONTAINER", "zigcdc-demo-cdc");

    private final DataSource connection = new SingleConnectionDataSource(
            "jdbc:mysql://" + System.getenv("MYSQL_HOST") + ":3306/directory", "demo", "demo-pass", true);
    private final JdbcClient database = JdbcClient.create(connection);
    private final TransactionTemplate transaction =
            new TransactionTemplate(new DataSourceTransactionManager(connection));
    private final SearchCluster search = new SearchCluster(System.getenv("ELASTICSEARCH_URL"), new SearchKey(""));
    private final ConnectorContainer container =
            new ConnectorContainer(System.getenv("DOCKER_URL"), CONNECTOR);
    private final Reconciliation reconciliation = new Reconciliation(database, search);
    private final ContainerRebuild rebuild = new ContainerRebuild(container, search, reconciliation,
            Path.of(System.getenv("CDC_STATE_DIR")), Path.of(System.getenv("MAPPINGS_DIR")));
    private final ConnectorProof proof = new ConnectorProof(
            new RowVersions(database), new Expectations(database, search), container, reconciliation, new Telemetry(), rebuild);

    @BeforeEach
    void theIndexIsComplete() {
        rebuild.resume();
        assertThat(rebuild.status().indexUsable()).isTrue();
    }

    @Test
    void theProxyAnswersOnlyWhatTheApplicationNeeds() {
        var docker = RestClient.create(System.getenv("DOCKER_URL") + "/containers/" + CONNECTOR);

        assertThat(docker.get().uri("/json").retrieve().body(String.class)).doesNotContain("MYSQL_PASSWORD");
        assertThatThrownBy(() -> docker.get().uri("/archive?path=/").retrieve().toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Forbidden.class);
    }

    @Test
    void aChangeInMySqlComesBackFullyMeasured() throws InterruptedException {
        var category = 900_000_001L;
        var link = 900_000_002L;
        cleanUp(category);

        try {
            var added = observe(ChangeKind.CATEGORY_ADDED, category, null, 0, database.sql("""
                    INSERT INTO categories (id, name, slug, path, id_path, top, link_count, subtree_count)
                    VALUES (?, 'Proof', 'proof', 'Proof', ?, 'Proof', 1, 1)""")
                    .params(category, "/" + category + "/"));
            assertMeasured(added);

            var saved = observe(ChangeKind.LINK_SAVED, category, link, 1, database.sql("""
                    INSERT INTO links (id, category_id, url, title, description, status)
                    VALUES (?, ?, 'https://example.org', 'Proof link', '', 'approved')""")
                    .params(link, category));
            assertMeasured(saved);
            assertThat(saved.documents()).isEqualTo(1);
            assertThat(saved.events()).anyMatch(line -> line.contains("Proof link"));

            var withdrawn = observe(ChangeKind.LINK_WITHDRAWN, category, link, 1,
                    database.sql("UPDATE links SET status = 'rejected' WHERE id = ?").param(link));
            assertMeasured(withdrawn);

            var published = observe(ChangeKind.LINK_PUBLISHED, category, link, 1,
                    database.sql("UPDATE links SET status = 'approved' WHERE id = ?").param(link));
            assertMeasured(published);

            var renamed = observe(ChangeKind.CATEGORY_RENAMED, category, null, 1, database
                    .sql("UPDATE categories SET name = 'Proven', path = 'Proven', top = 'Proven' WHERE id = ?")
                    .param(category));
            assertMeasured(renamed);
            assertThat(renamed.documents()).isEqualTo(1);

            database.sql("""
                    INSERT INTO categories (id, name, slug, path, id_path, top)
                    VALUES (?, 'Parent', 'parent', 'Parent', ?, 'Parent')""")
                    .params(PARENT, "/" + PARENT + "/")
                    .update();
            var moved = observe(ChangeKind.CATEGORY_MOVED, category, null, 1, database.sql("""
                    UPDATE categories
                    SET parent_id = ?, path = 'Parent › Proven', id_path = ?, top = 'Parent' WHERE id = ?""")
                    .params(PARENT, "/" + PARENT + "/" + category + "/", category));
            assertMeasured(moved);
            assertThat(moved.documents()).isEqualTo(1);

            var deleted = observe(ChangeKind.CATEGORY_DELETED, category, null, 1,
                    database.sql("DELETE FROM categories WHERE id = ?").param(category));
            assertMeasured(deleted);
            assertThat(deleted.documents()).isEqualTo(1);
        } finally {
            cleanUp(category);
        }
    }

    @Test
    void aRebuildCopiesEveryRowAgain() throws InterruptedException {
        var links = database.sql("SELECT COUNT(*) FROM links").query(Long.class).single();
        assumeTrue(links <= REBUILD_LINKS_LIMIT, "a rebuild of the full directory takes minutes");

        proof.startRebuild();
        var deadline = Instant.now().plus(Duration.ofMinutes(3));
        while (proof.rebuild().state() == RebuildState.RUNNING && Instant.now().isBefore(deadline)) {
            Thread.sleep(200);
        }

        var status = proof.rebuild();
        assertThat(status.state()).isEqualTo(RebuildState.DONE);
        assertThat(status.seconds()).isNotNull();
        assertThat(status.sync().checksumsMatch()).isTrue();
        assertThat(status.rowsDone()).isEqualTo(status.sync().mysqlLinks());
    }

    private ChangeReport observe(ChangeKind kind, long category, Long link, long rows, JdbcClient.StatementSpec write) {
        var committedAt = transaction.execute(status -> {
            write.update();

            return database.sql("SELECT UNIX_TIMESTAMP(NOW(6))").query(BigDecimal.class).single();
        });

        var report = proof.observe(new Change(
                kind, RowVersions.instant(committedAt), category, link == null ? List.of() : List.of(link), rows));
        System.out.println(kind + " " + report.documents() + " " + report.stages() + " " + report.connector());

        return report;
    }

    private void assertMeasured(ChangeReport report) {
        assertThat(report.stages().read()).isNotNull();
        assertThat(report.stages().acknowledged()).isNotNull();
        assertThat(report.stages().searchable()).isNotNull();
        assertThat(report.events()).isNotEmpty();
        assertThat(proof.sync().checksumsMatch()).isTrue();
        assertThat(report.connector().memoryBytes()).isPositive();
        assertThat(report.connector().binaryBytes()).isPositive();
    }

    private void cleanUp(long category) {
        database.sql("DELETE FROM categories WHERE id = ?").param(category).update();
        database.sql("DELETE FROM categories WHERE id = ?").param(PARENT).update();
    }
}
