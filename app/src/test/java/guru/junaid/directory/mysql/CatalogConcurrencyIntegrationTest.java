package guru.junaid.directory.mysql;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static guru.junaid.directory.mysql.MySqlFixture.category;
import static guru.junaid.directory.mysql.MySqlFixture.link;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.TextEmbedder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.resilience.retry.MethodRetryEvent;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(CatalogConcurrencyIntegrationTest.Retries.class)
class CatalogConcurrencyIntegrationTest extends MySqlTest {

    @Autowired
    CatalogAdmin admin;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    Retries retries;

    @MockitoSpyBean
    TextEmbedder embedder;

    @BeforeEach
    void forgetLockFailures() {
        retries.lockFailures.clear();
    }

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

    @Test
    void approvalsInAParentAndItsChildDoNotDeadlock() throws Exception {
        link(jdbc, 20, MUSIC, "Theory", "", "pending");

        whileLocked(ARTS, () -> admin.approvePending(GUITAR), () -> admin.approvePending(MUSIC));

        assertCountsAre(GUITAR, 4, 4);
        assertCountsAre(MUSIC, 1, 5);
        assertCountsAre(ARTS, 0, 5);
        assertThat(retries.lockFailures).isEmpty();
    }

    @Test
    void anApprovalThatDeadlocksWithARenameAboveItIsDoneAgain() throws Exception {
        category(jdbc, 5, BUSINESS, "Folk", "Business › Folk", "/4/5/", "Business", 0, 0);
        admin.move(GUITAR, 5);

        whileLocked(BUSINESS, () -> admin.approvePending(GUITAR), () -> admin.rename(5, "Blues"));

        assertThat(retries.lockFailures).isNotEmpty();
        assertThat(text("SELECT path FROM categories WHERE id = ?", GUITAR)).isEqualTo("Business › Blues › Guitar");
        assertCountsAre(GUITAR, 4, 4);
        assertCountsAre(5, 0, 4);
        assertCountsAre(BUSINESS, 0, 4);
    }

    @Test
    void aLockThatIsNotReleasedInTimeIsWaitedForOnce() throws Exception {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("SELECT id FROM categories WHERE id = ? FOR UPDATE").param(GUITAR).query(Long.class).single();

            assertThatThrownBy(() -> onAnotherThread(this::approveWaitingOneSecond))
                    .hasCauseInstanceOf(CannotAcquireLockException.class);
        });

        assertThat(retries.lockFailures).hasSize(1);
    }

    @RepeatedTest(10)
    void ofTwoOppositeMovesOneIsDoneAndTheOtherRefused() throws Exception {
        category(jdbc, 5, BUSINESS, "Folk", "Business › Folk", "/4/5/", "Business", 0, 0);
        var start = new CountDownLatch(1);

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var moves = List.of(
                    threads.submit(() -> moveAfter(start, MUSIC, 5)),
                    threads.submit(() -> moveAfter(start, 5, MUSIC)));
            start.countDown();

            assertThat(List.of(moves.get(0).get(10, SECONDS), moves.get(1).get(10, SECONDS))).containsExactlyInAnyOrder(true, false);
        }

        var isMusicUnderFolk = number("SELECT parent_id FROM categories WHERE id = ?", MUSIC) == 5;

        assertThat(text("SELECT id_path FROM categories WHERE id = ?", GUITAR)).isEqualTo(isMusicUnderFolk ? "/4/5/2/3/" : "/1/2/3/");
        assertThat(text("SELECT id_path FROM categories WHERE id = 5")).isEqualTo(isMusicUnderFolk ? "/4/5/" : "/1/2/5/");
        assertThat(retries.lockFailures).isEmpty();
    }

    @Test
    void deletingACategoryThatHasJustBeenGivenASubcategoryIsRefused() throws Exception {
        var delete = whileUncommitted(() -> admin.addCategory(GUITAR, "Slide"), () -> admin.deleteCategory(GUITAR));

        assertThatThrownBy(() -> delete.get(10, SECONDS))
                .hasCauseInstanceOf(Refusal.class)
                .hasMessageContaining("subcategories");
    }

    @Test
    void vectorsAreMadeWhileNoRowIsLocked() throws Exception {
        var unlocked = new ArrayList<Boolean>();

        doAnswer(call -> {
            unlocked.add(onAnotherThread(this::everyRowIsUnlocked));

            return call.callRealMethod();
        }).when(embedder).document(any(), any(), any());

        admin.addLink(new LinkDraft(GUITAR, "https://new.example", "New link", "Fresh.", null));
        edit(11, null, null);
        moveToBusiness(11L, 12L, 13L);

        assertThat(unlocked).containsExactly(true, true, true, true, true);
    }

    @Test
    void aTextChangedWhileTheVectorsAreMadeIsNotStoredWithAStaleVector() throws Exception {
        rewriteDuringTheNextEmbedding(12);
        moveToBusiness(11L, 12L);

        rewriteDuringTheNextEmbedding(13);
        edit(13, BUSINESS, null);

        assertThat(storedVector(11)).isEqualTo(vector("Business", "Slide Guitar Primer", "Lessons for beginners."));
        assertThat(storedVector(12)).isEqualTo(vector("Business", "Rewritten", "Meanwhile."));
        assertThat(storedVector(13)).isEqualTo(vector("Business", "Glass Slides", "Edited."));
    }

    @Test
    void aCategoryRenamedWhileTheVectorsAreMadeGivesTheLinksItsNewPath() throws Exception {
        duringTheNextEmbedding(() -> admin.rename(BUSINESS, "Trade"));

        moveToBusiness(11L);

        assertThat(storedVector(11)).isEqualTo(vector("Trade", "Slide Guitar Primer", "Lessons for beginners."));
    }

    private void rewriteDuringTheNextEmbedding(long link) {
        duringTheNextEmbedding(() ->
                jdbc.sql("UPDATE links SET title = 'Rewritten', description = 'Meanwhile.' WHERE id = ?").param(link).update());
    }

    private void duringTheNextEmbedding(Supplier<Object> meanwhile) {
        var isDone = new AtomicBoolean();

        doAnswer(call -> {
            if (isDone.compareAndSet(false, true)) {
                onAnotherThread(meanwhile);
            }

            return call.callRealMethod();
        }).when(embedder).document(any(), any(), any());
    }

    private Change approveWaitingOneSecond() {
        return new TransactionTemplate(transactions).execute(status -> {
            jdbc.sql("SET SESSION innodb_lock_wait_timeout = 1").update();

            try {
                return admin.approvePending(GUITAR);
            } finally {
                jdbc.sql("SET SESSION innodb_lock_wait_timeout = DEFAULT").update();
            }
        });
    }

    private boolean everyRowIsUnlocked() {
        return new TransactionTemplate(transactions).execute(status -> {
            jdbc.sql("SELECT id FROM categories FOR UPDATE NOWAIT").query(Long.class).list();
            jdbc.sql("SELECT id FROM links FOR UPDATE NOWAIT").query(Long.class).list();

            return true;
        });
    }

    private static <T> T onAnotherThread(Supplier<T> action) throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            return threads.submit(action::get).get(10, SECONDS);
        }
    }

    private String storedVector(long link) {
        return text("SELECT HEX(embedding) FROM links WHERE id = ?", link);
    }

    private String vector(String path, String title, String description) {
        return HexFormat.of().withUpperCase().formatHex(embedder.document(path, title, description));
    }

    private boolean moveAfter(CountDownLatch start, long category, long parent) {
        await(start);

        try {
            admin.move(category, parent);

            return true;
        } catch (Refusal refusal) {
            return false;
        }
    }

    private void whileLocked(long category, Supplier<Change> first, Supplier<Change> second) throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var changes = new ArrayList<Future<Change>>();

            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.sql("SELECT id FROM categories WHERE id = ? FOR UPDATE").param(category).query(Long.class).single();

                for (var action : List.of(first, second)) {
                    var change = threads.submit(action::get);
                    assertThatThrownBy(() -> change.get(500, MILLISECONDS)).isInstanceOf(TimeoutException.class);
                    changes.add(change);
                }
            });

            for (var change : changes) {
                assertThat(change.get(10, SECONDS)).isNotNull();
            }
        }
    }

    private Change moveToBusiness(Long... links) {
        return admin.moveLinks(List.of(links), BUSINESS).change();
    }

    private Change edit(long link, Long category, LinkStatus status) {
        var draft = new LinkDraft(category, "https://edited.example", "Glass Slides", "Edited.", status);

        return admin.editLink(link, null, draft).change();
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

    static class Retries {

        private final List<CannotAcquireLockException> lockFailures = new CopyOnWriteArrayList<>();

        @EventListener
        void on(MethodRetryEvent event) {
            if (event.getFailure() instanceof CannotAcquireLockException failure) {
                lockFailures.add(failure);
            }
        }
    }
}
