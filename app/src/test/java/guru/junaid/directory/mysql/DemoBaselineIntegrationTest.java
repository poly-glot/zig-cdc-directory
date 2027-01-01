package guru.junaid.directory.mysql;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static guru.junaid.directory.mysql.MySqlFixture.fillGuitar;
import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.LinkStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class DemoBaselineIntegrationTest extends MySqlTest {

    private static final String CATEGORIES = "SELECT * FROM %s ORDER BY id";
    private static final String LINKS = """
            SELECT id, category_id, url, title, description, status, HEX(embedding), created_at, updated_at
            FROM %s ORDER BY id
            """;

    @Autowired
    CatalogAdmin admin;

    @Autowired
    DemoBaseline baseline;

    @Autowired
    DataSource dataSource;

    @BeforeEach
    void takeBaseline() {
        fillGuitar(jdbc);
        runScript("baseline.sql");
        jdbc.sql("INSERT INTO categories_loading SELECT * FROM categories").update();
        jdbc.sql("INSERT INTO links_loading SELECT * FROM links").update();
        runScript("baseline_swap.sql");
    }

    @Test
    void restoresAddedEditedAndDeletedLinks() {
        admin.addLink(new LinkDraft(GUITAR, "https://new.example/", "New", "Added.", LinkStatus.APPROVED));
        admin.editLink(11, null, new LinkDraft(GUITAR, "https://11.example/", "Renamed", "Changed.", null));
        admin.deleteLink(12);
        admin.approvePending(GUITAR);

        baseline.restore();

        assertRestored();
    }

    @Test
    void restoresACategoryDeletedWithMoreLinksThanOneBatch() {
        admin.deleteCategory(GUITAR);

        var restored = baseline.restore();

        assertThat(restored).isGreaterThan(DemoBaseline.BATCH);
        assertRestored();
    }

    @Test
    void restoresRenamedMovedAndAddedCategoriesThatTookABaselinePath() {
        admin.rename(MUSIC, "Tunes");
        var usurper = admin.addCategory(ARTS, "Music").categoryId();
        admin.moveLinks(List.of(11L), usurper);
        admin.move(GUITAR, BUSINESS);

        baseline.restore();

        assertRestored();
    }

    @Test
    void aSecondRestoreChangesNothing() {
        admin.rename(ARTS, "Crafts");
        baseline.restore();

        assertThat(baseline.restore()).isZero();
    }

    @Test
    void theMarkerKeepsTheFirstChangeUntilTheDataIsRestored() {
        baseline.markChanged();
        var first = baseline.firstChange();
        baseline.markChanged();

        assertThat(baseline.firstChange()).isEqualTo(first).isPresent();

        baseline.markRestored();

        assertThat(baseline.firstChange()).isEmpty();
    }

    @Test
    void aFreshInstanceFinishesARestoreThatWasDue() {
        admin.deleteLink(11);
        baseline.markChanged();
        var later = Instant.now().plus(Duration.ofHours(2));

        var demo = new DemoReset(baseline, "PT1H", () -> later, Runnable::run);
        var restored = new AtomicReference<>(false);
        demo.restoreIfDue(() -> false, () -> restored.set(true));

        assertThat(restored).hasValue(true);
        assertThat(baseline.firstChange()).isEmpty();
        assertRestored();
    }

    @Test
    void aMissingBaselineTableMeansNoBaseline() {
        assertThat(baseline.isTaken()).isTrue();

        jdbc.sql("DROP TABLE links_baseline").update();

        assertThat(baseline.isTaken()).isFalse();
    }

    @Test
    void anEmptyBaselineMeansNoBaseline() {
        jdbc.sql("DELETE FROM links_baseline").update();

        assertThat(baseline.isTaken()).isFalse();
    }

    private void assertRestored() {
        assertThat(rows(CATEGORIES, "categories")).isEqualTo(rows(CATEGORIES, "categories_baseline"));
        assertThat(rows(LINKS, "links")).isEqualTo(rows(LINKS, "links_baseline"));
    }

    private List<Map<String, Object>> rows(String query, String table) {
        return jdbc.sql(query.formatted(table)).query().listOfRows();
    }

    private void runScript(String name) {
        new ResourceDatabasePopulator(new FileSystemResource("../load/" + name)).execute(dataSource);
    }
}
