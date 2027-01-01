package guru.junaid.directory.proof;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.SyncCheck;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ReconciliationIntegrationTest {

    private static final Stores STORES = new Stores();

    private final List<Thread> asking = new CopyOnWriteArrayList<>();
    private Reconciliation reconciliation;

    @BeforeAll
    static void start() {
        STORES.start();
    }

    @AfterAll
    static void stop() {
        STORES.close();
    }

    @BeforeEach
    void aCompleteCopy() throws IOException {
        STORES.seed();
        STORES.copy(ARTS, MUSIC, GUITAR, BUSINESS);
        STORES.copyLinksOf(GUITAR);
        reconciliation = new Reconciliation(STORES.database(), new SearchCluster(STORES.url(), new SearchKey("")) {
            @Override
            JsonNode search(String index, Map<String, ?> body) {
                asking.add(Thread.currentThread());

                return super.search(index, body);
            }
        });
    }

    @Test
    void aCompleteCopyAgrees() {
        assertThat(reconciliation.check()).isEqualTo(new SyncCheck(2, 2, true));
        assertThat(asking).hasSize(2).allMatch(Thread::isVirtual);
    }

    @Test
    void aLostDocumentIsSeen() {
        STORES.delete("links", 11);

        assertThat(reconciliation.check()).isEqualTo(new SyncCheck(2, 1, false));
    }

    @Test
    void aDocumentTooManyIsSeen() {
        STORES.write("links", 13, Map.of("id", 13, "updated_at", 0));

        assertThat(reconciliation.check()).isEqualTo(new SyncCheck(2, 3, false));
    }

    @Test
    void aLostUpdateIsSeen() {
        STORES.write("links", 11, Map.of("id", 11, "updated_at", 0));

        assertThat(reconciliation.check()).isEqualTo(new SyncCheck(2, 2, false));
    }

    @Test
    void aLostCategoryIsSeen() {
        STORES.delete("categories", BUSINESS);

        assertThat(reconciliation.check()).isEqualTo(new SyncCheck(2, 2, false));
    }
}
