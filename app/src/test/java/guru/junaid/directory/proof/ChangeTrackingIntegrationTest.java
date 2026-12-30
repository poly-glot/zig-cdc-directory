package guru.junaid.directory.proof;

import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class ChangeTrackingIntegrationTest {

    private static final long SLIDE_GUITAR = 11;
    private static final Stores STORES = new Stores();

    private static JdbcClient database;
    private static Expectations expectations;

    private RowVersions versions;

    @BeforeAll
    static void start() {
        database = STORES.start().database();
        expectations = new Expectations(database, STORES.search());
    }

    @AfterAll
    static void stop() {
        STORES.close();
    }

    @BeforeEach
    void seed() throws IOException {
        STORES.seed();
        STORES.copy(MUSIC, GUITAR, BUSINESS);
        STORES.copyLinksOf(GUITAR);
        versions = new RowVersions(database);
    }

    @Test
    void aMoveWithoutLinksIsSearchableOnlyWhenEveryCategoryHasArrived() {
        database.sql("DELETE FROM links").update();
        STORES.search().recreate("links", "{\"mappings\":{\"properties\":{\"category_id\":{\"type\":\"long\"}}}}");

        var isSearchable = moveMusicUnderBusiness();

        assertThat(isSearchable.getAsBoolean()).isFalse();

        STORES.copy(MUSIC);
        assertThat(isSearchable.getAsBoolean()).isFalse();

        STORES.copy(GUITAR);
        assertThat(isSearchable.getAsBoolean()).isTrue();
    }

    @Test
    void aMoveWithLinksIsSearchableOnlyWhenTheLinksHaveArrivedToo() {
        var isSearchable = moveMusicUnderBusiness();

        STORES.copy(MUSIC, GUITAR);
        assertThat(isSearchable.getAsBoolean()).isFalse();

        STORES.copyLinksOf(GUITAR);
        assertThat(isSearchable.getAsBoolean()).isTrue();
    }

    @Test
    void aRenameIsSearchableOnlyWhenTheSubtreeHasArrived() {
        database.sql("""
                        UPDATE categories
                        SET name = IF(id = 2, 'Sound', name), path = REPLACE(path, 'Music', 'Sound')
                        WHERE id_path LIKE '/1/2/%'""")
                .update();
        var isSearchable = expectation(ChangeKind.CATEGORY_RENAMED);

        STORES.copy(MUSIC);
        STORES.copyLinksOf(GUITAR);
        assertThat(isSearchable.getAsBoolean()).isFalse();

        STORES.copy(GUITAR);
        assertThat(isSearchable.getAsBoolean()).isTrue();
    }

    @Test
    void aMovedLinkIsSearchableOnlyUnderItsNewCategory() {
        database.sql("UPDATE links SET category_id = ? WHERE id = ?").params(MUSIC, SLIDE_GUITAR).update();
        var isSearchable = expectation(change(ChangeKind.LINK_SAVED, SLIDE_GUITAR));

        copySlideGuitar("Arts › Music › Guitar");
        assertThat(isSearchable.getAsBoolean()).isFalse();

        copySlideGuitar("Arts › Music");
        assertThat(isSearchable.getAsBoolean()).isTrue();
    }

    @Test
    void aWithdrawnLinkIsReportedOnceItIsGoneFromSearch() {
        database.sql("UPDATE links SET status = 'rejected' WHERE id = ?").param(SLIDE_GUITAR).update();
        var isGone = expectation(change(ChangeKind.LINK_WITHDRAWN, SLIDE_GUITAR));

        assertThat(isGone.getAsBoolean()).isFalse();

        STORES.search().recreate("links", "{}");
        assertThat(isGone.getAsBoolean()).isTrue();
    }

    @Test
    void anAddedCategoryIsSearchableOnlyOnceItHasArrived() {
        STORES.delete("categories", MUSIC);
        var isSearchable = expectation(ChangeKind.CATEGORY_ADDED);

        assertThat(isSearchable.getAsBoolean()).isFalse();

        STORES.copy(MUSIC);
        assertThat(isSearchable.getAsBoolean()).isTrue();
    }

    @Test
    void aDeletedCategoryIsGoneOnlyWhenItsLinksAreGoneToo() {
        var isGone = expectation(changeOf(ChangeKind.CATEGORY_DELETED, GUITAR));

        assertThat(isGone.getAsBoolean()).isFalse();

        STORES.delete("categories", GUITAR);
        assertThat(isGone.getAsBoolean()).isFalse();

        STORES.delete("links", 11);
        STORES.delete("links", 12);
        assertThat(isGone.getAsBoolean()).isTrue();
    }

    @Test
    void approvedLinksAreSearchableOnlyWhenAllOfThemAre() {
        database.sql("UPDATE links SET status = 'approved' WHERE category_id = ? AND status = 'pending'")
                .param(GUITAR)
                .update();
        var isSearchable = expectation(changeOf(ChangeKind.LINKS_APPROVED, GUITAR));

        assertThat(isSearchable.getAsBoolean()).isFalse();

        STORES.copyLinksOf(GUITAR);
        assertThat(isSearchable.getAsBoolean()).isTrue();
    }

    @Test
    void approvedLinksAreClaimedByTheirCategory() {
        var approved = versions.claim(changeOf(ChangeKind.LINKS_APPROVED, GUITAR));

        assertThat(approved).hasValueSatisfying(version -> {
            assertThat(version.column()).isEqualTo("category_id");
            assertThat(version.value()).isEqualTo(GUITAR);
        });
    }

    @Test
    void severalLinksAreSearchableOrGoneOnlyWhenAllOfThemAre() {
        database.sql("UPDATE links SET title = CONCAT(title, ', revised') WHERE id IN (11, 12)").update();
        var isSearchable = expectation(change(ChangeKind.LINK_SAVED, 11L, 12L));

        copySlideGuitar("Arts › Music › Guitar");
        assertThat(isSearchable.getAsBoolean()).isFalse();

        copyLink(12, "Arts › Music › Guitar");
        assertThat(isSearchable.getAsBoolean()).isTrue();

        var isGone = expectations.of(change(ChangeKind.LINK_DELETED, 11L, 12L)).orElseThrow();
        assertThat(isGone.getAsBoolean()).isFalse();

        STORES.search().recreate("links", "{}");
        assertThat(isGone.getAsBoolean()).isTrue();
    }

    @Test
    void measuringAnyKindOfChangeGivesItsConnectionBack() {
        try (var pool = new HikariDataSource()) {
            pool.setConnectionTimeout(1000);
            pool.setDataSource(STORES.source());
            pool.setMaximumPoolSize(1);

            var pooled = JdbcClient.create(pool);
            var pooledVersions = new RowVersions(pooled);
            var pooledExpectations = new Expectations(pooled, STORES.search());

            for (var kind : ChangeKind.values()) {
                var change = change(kind, SLIDE_GUITAR);
                pooledVersions.claim(change);
                pooledExpectations.of(change);

                assertThat(pool.getHikariPoolMXBean().getActiveConnections()).as(kind.name()).isZero();
            }
        }
    }

    @Test
    void severalLinksAreNotWaitedForWhenOneWasWrittenAgain() {
        var first = change(ChangeKind.LINK_SAVED, 11L, 12L);
        database.sql("UPDATE links SET title = 'Written again' WHERE id = 12").update();

        assertThat(expectations.of(first)).isEmpty();
    }

    @Test
    void aLinkCanBeWithdrawnMoreThanOnce() {
        for (var status : new String[] {"rejected", "pending"}) {
            database.sql("UPDATE links SET status = ? WHERE id = ?").params(status, SLIDE_GUITAR).update();

            assertThat(versions.claim(change(ChangeKind.LINK_WITHDRAWN, SLIDE_GUITAR))).isPresent();
        }
    }

    @Test
    void aSavedLinkIsClaimedByTheTimeMySqlHolds() {
        var saved = save("Slide Guitar, revised");
        var updatedAt = database.sql("SELECT UNIX_TIMESTAMP(updated_at) FROM links WHERE id = ?")
                .param(SLIDE_GUITAR)
                .query(BigDecimal.class)
                .single();

        assertThat(versions.claim(saved)).hasValue(RowVersion.written("links", "id", SLIDE_GUITAR, RowVersions.instant(updatedAt)));
    }

    @Test
    void aRowWrittenAgainSinceTheChangeCannotBeClaimed() {
        var first = save("Slide Guitar, first");
        var second = save("Slide Guitar, second");

        assertThat(versions.claim(first)).isEmpty();
        assertThat(versions.claim(second)).isPresent();
    }

    @Test
    void aSaveThatChangedNothingCannotClaimTheSaveBefore() {
        var first = save("Slide Guitar, revised");
        assertThat(versions.claim(first)).isPresent();

        var unchanged = save("Slide Guitar, revised");
        assertThat(versions.claim(unchanged)).isEmpty();
    }

    private Change save(String title) {
        database.sql("UPDATE links SET title = ? WHERE id = ?").params(title, SLIDE_GUITAR).update();

        return change(ChangeKind.LINK_SAVED, SLIDE_GUITAR);
    }

    private BooleanSupplier moveMusicUnderBusiness() {
        database.sql("""
                        UPDATE categories
                        SET parent_id = IF(id = 2, 4, parent_id),
                            path = REPLACE(path, 'Arts › ', 'Business › '),
                            id_path = REPLACE(id_path, '/1/2/', '/4/2/'),
                            top = 'Business'
                        WHERE id_path LIKE '/1/2/%'""")
                .update();

        return expectation(ChangeKind.CATEGORY_MOVED);
    }

    private BooleanSupplier expectation(ChangeKind kind) {
        return expectation(change(kind));
    }

    private BooleanSupplier expectation(Change change) {
        assertThat(versions.claim(change)).isPresent();

        return expectations.of(change).orElseThrow();
    }

    private static void copySlideGuitar(String path) {
        copyLink(SLIDE_GUITAR, path);
    }

    private static void copyLink(long id, String path) {
        var updatedAt = database.sql("SELECT FLOOR(UNIX_TIMESTAMP(updated_at) * 1000) FROM links WHERE id = ?")
                .param(id)
                .query(Long.class)
                .single();

        STORES.write("links", id, Map.of(
                "category", Map.of("path", path), "id", id, "updated_at", updatedAt));
        STORES.search().refresh("links");
    }

    private static Change change(ChangeKind kind, Long... links) {
        return change(kind, MUSIC, List.of(links));
    }

    private static Change changeOf(ChangeKind kind, long categoryId) {
        return change(kind, categoryId, List.of());
    }

    private static Change change(ChangeKind kind, long categoryId, List<Long> links) {
        var now = database.sql("SELECT UNIX_TIMESTAMP(NOW(6))").query(BigDecimal.class).single();

        return new Change(kind, RowVersions.instant(now), categoryId, links, 1);
    }
}
