package guru.junaid.directory.mysql;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.LinkStatus;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class CatalogConcurrencyIntegrationTest extends MySqlTest {

    @Autowired
    CatalogAdmin admin;

    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void anEditThatWaitsForApproveKeepsTheLinkApproved() throws Exception {
        var edit = whileUncommitted(
                () -> admin.approvePending(GUITAR),
                () -> edit(13, null, null));

        assertThat(edit.get(10, SECONDS).rows()).isEqualTo(1);
        assertThat(text("SELECT status FROM links WHERE id = 13")).isEqualTo("approved");
        assertThat(text("SELECT title FROM links WHERE id = 13")).isEqualTo("Glass Slides");
        assertCounts(4);
    }

    @Test
    void aDeleteThatWaitsForApproveStillLowersTheCounts() throws Exception {
        var delete = whileUncommitted(() -> admin.approvePending(GUITAR), () -> admin.deleteLink(13));

        assertThat(delete.get(10, SECONDS).rows()).isEqualTo(1);
        assertThat(number("SELECT COUNT(*) FROM links WHERE id = 13")).isZero();
        assertThat(number("SELECT COUNT(*) FROM links WHERE status = 'approved'")).isEqualTo(3);
        assertCounts(3);
    }

    @Test
    void theSecondOfTwoDeletesIsToldTheLinkIsGone() throws Exception {
        var second = whileUncommitted(() -> admin.deleteLink(11), () -> admin.deleteLink(11));

        assertThatThrownBy(() -> second.get(10, SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(Refusal.class)
                .hasMessageContaining("That link no longer exists.");
        assertCounts(1);
    }

    @Test
    void anEditThatRejectsAndMovesALinkWaitsForApproveInItsOldCategory() throws Exception {
        var edit = whileUncommitted(
                () -> admin.approvePending(GUITAR),
                () -> edit(13, BUSINESS, LinkStatus.REJECTED));

        assertThat(edit.get(10, SECONDS).rows()).isEqualTo(1);
        assertFiled(13, BUSINESS, "rejected");
        assertCounts(3);
        assertCountsAre(BUSINESS, 0, 0);
    }

    @Test
    void approveInTheOldCategoryWaitsForAnEditThatTakesALinkAway() throws Exception {
        var approve = whileUncommitted(
                () -> edit(13, BUSINESS, LinkStatus.APPROVED),
                () -> admin.approvePending(GUITAR));

        assertThat(approve.get(10, SECONDS).rows()).isEqualTo(1);
        assertFiled(13, BUSINESS, "approved");
        assertCounts(3);
        assertCountsAre(BUSINESS, 1, 1);
    }

    @Test
    void approveInTheNewCategoryAlsoApprovesTheLinkMovedThere() throws Exception {
        var approve = whileUncommitted(
                () -> edit(11, BUSINESS, LinkStatus.PENDING),
                () -> admin.approvePending(BUSINESS));

        assertThat(approve.get(10, SECONDS).rows()).isEqualTo(1);
        assertFiled(11, BUSINESS, "approved");
        assertCounts(1);
        assertCountsAre(BUSINESS, 1, 1);
    }

    @Test
    void anEditIntoACategoryWaitsForApproveThere() throws Exception {
        var edit = whileUncommitted(
                () -> admin.approvePending(BUSINESS),
                () -> edit(13, BUSINESS, LinkStatus.APPROVED));

        assertThat(edit.get(10, SECONDS).rows()).isEqualTo(1);
        assertFiled(13, BUSINESS, "approved");
        assertCounts(2);
        assertCountsAre(BUSINESS, 1, 1);
    }

    @Test
    void theSecondOfTwoMovesOfOneLinkIsToldItHasMoved() throws Exception {
        var second = whileUncommitted(() -> edit(11, MUSIC, null), () -> edit(11, BUSINESS, LinkStatus.REJECTED));

        assertThatThrownBy(() -> second.get(10, SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(Refusal.class)
                .hasMessageContaining("Someone else has just moved this link. Open it again.");
        assertFiled(11, MUSIC, "approved");
        assertCountsAre(GUITAR, 1, 1);
        assertCountsAre(MUSIC, 1, 2);
        assertCountsAre(ARTS, 0, 2);
        assertCountsAre(BUSINESS, 0, 0);
    }

    @Test
    void aMoveOfSeveralLinksIsRefusedWholeWhenOneOfThemHasJustMoved() throws Exception {
        var bulk = whileUncommitted(() -> edit(11, MUSIC, null), () -> moveToBusiness(11L, 12L, 13L));

        assertThatThrownBy(() -> bulk.get(10, SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(Refusal.class)
                .hasMessageContaining("Someone else has just moved or deleted one of these links. Open the list again.");
        assertFiled(11, MUSIC, "approved");
        assertFiled(12, GUITAR, "approved");
        assertFiled(13, GUITAR, "pending");
        assertCountsAre(GUITAR, 1, 1);
        assertCountsAre(MUSIC, 1, 2);
        assertCountsAre(ARTS, 0, 2);
        assertCountsAre(BUSINESS, 0, 0);
    }

    @Test
    void aMoveOfOneLinkIsRefusedWhenAMoveOfSeveralHasJustTakenIt() throws Exception {
        var single = whileUncommitted(() -> moveToBusiness(11L, 12L, 13L), () -> edit(11, MUSIC, null));

        assertThatThrownBy(() -> single.get(10, SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(Refusal.class)
                .hasMessageContaining("Someone else has just moved this link. Open it again.");
        assertFiled(11, BUSINESS, "approved");
        assertFiled(12, BUSINESS, "approved");
        assertFiled(13, BUSINESS, "pending");
        assertCounts(0);
        assertCountsAre(BUSINESS, 2, 2);
    }

    private Change moveToBusiness(Long... links) {
        return admin.moveLinks(List.of(links), BUSINESS).change();
    }

    private Change edit(long link, Long category, LinkStatus status) {
        var draft = new LinkDraft(category, "https://edited.example", "Glass Slides", "Edited.", status);

        return admin.editLink(link, draft).change();
    }

    private void assertFiled(long link, long category, String status) {
        assertThat(number("SELECT category_id FROM links WHERE id = ?", link)).isEqualTo(category);
        assertThat(text("SELECT status FROM links WHERE id = ?", link)).isEqualTo(status);
    }

    private void assertCountsAre(long category, long links, long subtree) {
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", category)).isEqualTo(links);
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", category)).isEqualTo(subtree);
    }

    private Future<Change> whileUncommitted(Supplier<Change> first, Supplier<Change> second) throws Exception {
        var written = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var holder = threads.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                var change = first.get();
                written.countDown();
                await(release);
                return change;
            }));

            assertThat(written.await(10, SECONDS)).isTrue();

            var waiter = threads.submit(second::get);

            assertThatThrownBy(() -> waiter.get(500, MILLISECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(10, SECONDS);

            return waiter;
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, SECONDS);
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    private void assertCounts(long approved) {
        assertCountsAre(GUITAR, approved, approved);
        assertCountsAre(MUSIC, 0, approved);
        assertCountsAre(ARTS, 0, approved);
    }
}
