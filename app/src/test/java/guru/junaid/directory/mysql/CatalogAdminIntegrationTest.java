package guru.junaid.directory.mysql;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.LinkStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CatalogAdminIntegrationTest extends MySqlTest {

    @Autowired
    CatalogAdmin admin;

    @Test
    void newLinkIsPendingAndStoredWithItsVector() {
        var change = admin
                .addLink(new LinkDraft(GUITAR, "https://new.example", "New link", "Fresh.", null))
                .change();

        assertThat(change.kind()).isEqualTo(ChangeKind.LINK_SAVED);
        assertThat(change.rows()).isZero();
        assertThat(text("SELECT status FROM links WHERE id = ?", change.linkIds().getFirst())).isEqualTo("pending");
        assertThat(number("SELECT LENGTH(embedding) FROM links WHERE id = ?", change.linkIds().getFirst())).isEqualTo(384);
        assertCounts(2, 2, 2);
    }

    @Test
    void editingAnApprovedLinkTouchesItsOneDocument() {
        var change = admin
                .editLink(11, new LinkDraft(null, "https://11.example", "Bottleneck Primer", "Lessons.", null))
                .change();

        assertThat(change.rows()).isEqualTo(1);
        assertThat(text("SELECT title FROM links WHERE id = 11")).isEqualTo("Bottleneck Primer");
        assertThat(Duration.between(change.committedAt(), Instant.now()).abs()).isLessThan(Duration.ofMinutes(1));
    }

    @Test
    void eachStatusChangeMovesTheCountsOnce() {
        assertThat(edit(11, null, LinkStatus.REJECTED).change().kind()).isEqualTo(ChangeKind.LINK_WITHDRAWN);
        assertCounts(1, 1, 1);

        assertThat(edit(11, null, LinkStatus.PENDING).change().rows()).isZero();
        assertCounts(1, 1, 1);

        assertThat(edit(11, null, LinkStatus.APPROVED).change().kind()).isEqualTo(ChangeKind.LINK_PUBLISHED);
        assertCounts(2, 2, 2);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", GUITAR)).isEqualTo(2);
    }

    @Test
    void anApprovedLinkMovedToItsParentCategoryLeavesTheSharedAncestorsAlone() {
        var moved = edit(11, MUSIC, null);

        assertThat(moved.movedTo()).isEqualTo("Arts › Music");
        assertCounts(2, 2, 1);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", MUSIC)).isEqualTo(1);

        edit(11, GUITAR, null);

        assertCounts(2, 2, 2);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", MUSIC)).isZero();
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", GUITAR)).isEqualTo(2);
    }

    @Test
    void aLinkMovedAndChangedInStatusIsCountedOnlyWhereItIsApproved() {
        edit(11, BUSINESS, LinkStatus.REJECTED);
        assertCounts(1, 1, 1);
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", BUSINESS)).isZero();

        edit(13, BUSINESS, LinkStatus.APPROVED);
        assertCounts(1, 1, 1);
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", BUSINESS)).isEqualTo(1);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", BUSINESS)).isEqualTo(1);
    }

    @Test
    void theVectorIsMadeAgainOnlyWhenTheTextOrTheCategoryChanges() {
        edit(11, null, LinkStatus.REJECTED);
        assertThat(number("SELECT embedding IS NULL FROM links WHERE id = 11")).isEqualTo(1);

        edit(11, BUSINESS, null);
        assertThat(text("SELECT HEX(LEFT(embedding, 1)) FROM links WHERE id = 11")).isEqualTo("08");
    }

    @Test
    void aMoveToAMissingCategoryIsRefused() {
        assertThatThrownBy(() -> edit(11, 999L, LinkStatus.REJECTED))
                .isInstanceOf(Refusal.class)
                .hasMessage("That category no longer exists.");

        assertThat(text("SELECT status FROM links WHERE id = 11")).isEqualTo("approved");
        assertCounts(2, 2, 2);
    }

    @Test
    void deletingAnApprovedLinkLowersCountsAndDeletingAPendingOneDoesNot() {
        assertThat(admin.deleteLink(11).rows()).isEqualTo(1);
        assertThat(admin.deleteLink(13).rows()).isZero();

        assertCounts(1, 1, 1);
    }

    @Test
    void reviewingSelectedLinksCountsOnlyTheOnesThatChange() {
        var approved = admin.reviewLinks(List.of(15L, 11L, 13L), LinkStatus.APPROVED);

        assertThat(approved.changed()).isEqualTo(2);
        assertThat(approved.change().linkIds()).containsExactly(13L, 15L);
        assertCounts(4, 4, 4);

        var rejected = admin.reviewLinks(List.of(11L, 13L, 14L), LinkStatus.REJECTED);

        assertThat(rejected.changed()).isEqualTo(3);
        assertThat(rejected.change().kind()).isEqualTo(ChangeKind.LINK_WITHDRAWN);
        assertThat(rejected.change().linkIds()).containsExactly(11L, 13L);
        assertCounts(2, 2, 2);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", GUITAR)).isEqualTo(2);
    }

    @Test
    void selectedLinksMoveFromSeveralCategoriesAndKeepEveryCount() {
        edit(12, MUSIC, null);

        var moved = admin.moveLinks(List.of(11L, 12L, 13L), MUSIC);

        assertThat(moved.changed()).isEqualTo(2);
        assertThat(moved.change().linkIds()).containsExactly(11L);
        assertThat(text("SELECT HEX(LEFT(embedding, 1)) FROM links WHERE id = 11")).isEqualTo("0C");
        assertCounts(2, 2, 0);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", MUSIC)).isEqualTo(2);

        edit(11, GUITAR, null);
        admin.moveLinks(List.of(11L, 12L, 13L), BUSINESS);

        assertCounts(0, 0, 0);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", MUSIC)).isZero();
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", BUSINESS)).isEqualTo(2);
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", BUSINESS)).isEqualTo(2);
    }

    @Test
    void selectedLinksAreDeletedTogetherOrNotAtAll() {
        assertThatThrownBy(() -> admin.deleteLinks(List.of(11L, 999L)))
                .isInstanceOf(Refusal.class)
                .hasMessage("Someone else has just moved or deleted one of these links. Open the list again.");
        assertCounts(2, 2, 2);

        var deleted = admin.deleteLinks(List.of(11L, 13L));

        assertThat(deleted.changed()).isEqualTo(2);
        assertThat(deleted.change().rows()).isEqualTo(1);
        assertThat(number("SELECT COUNT(*) FROM links")).isEqualTo(3);
        assertCounts(1, 1, 1);
    }

    @Test
    void approveAllMovesEveryPendingLinkAndItsCounts() {
        var change = admin.approvePending(GUITAR);

        assertThat(change.rows()).isEqualTo(2);
        assertThat(number("SELECT COUNT(*) FROM links WHERE status = 'approved'")).isEqualTo(4);
        assertThat(number("SELECT COUNT(*) FROM links WHERE status = 'rejected'")).isEqualTo(1);
        assertThat(number("SELECT link_count FROM categories WHERE id = ?", GUITAR)).isEqualTo(4);
        assertCounts(4, 4, 4);
    }

    @Test
    void renamingATopCategoryRewritesPathAndTopOfTheSubtree() {
        var change = admin.rename(ARTS, "Culture");

        assertThat(change.rows()).isEqualTo(2);
        assertThat(text("SELECT path FROM categories WHERE id = ?", GUITAR)).isEqualTo("Culture › Music › Guitar");
        assertThat(text("SELECT top FROM categories WHERE id = ?", GUITAR)).isEqualTo("Culture");
        assertThat(text("SELECT name FROM categories WHERE id = ?", MUSIC)).isEqualTo("Music");
        assertThat(text("SELECT path FROM categories WHERE id = ?", BUSINESS)).isEqualTo("Business");
    }

    @Test
    void renamingAnInnerCategoryKeepsTheTop() {
        admin.rename(MUSIC, "Sound");

        assertThat(text("SELECT path FROM categories WHERE id = ?", MUSIC)).isEqualTo("Arts › Sound");
        assertThat(text("SELECT path FROM categories WHERE id = ?", GUITAR)).isEqualTo("Arts › Sound › Guitar");
        assertThat(text("SELECT top FROM categories WHERE id = ?", GUITAR)).isEqualTo("Arts");
    }

    @Test
    void movingRewritesPathsIdPathsTopAndAncestorCounts() {
        var change = admin.move(MUSIC, BUSINESS);

        assertThat(change.rows()).isEqualTo(2);
        assertThat(number("SELECT parent_id FROM categories WHERE id = ?", MUSIC)).isEqualTo(BUSINESS);
        assertThat(text("SELECT path FROM categories WHERE id = ?", GUITAR)).isEqualTo("Business › Music › Guitar");
        assertThat(text("SELECT id_path FROM categories WHERE id = ?", GUITAR)).isEqualTo("/4/2/3/");
        assertThat(text("SELECT top FROM categories WHERE id = ?", GUITAR)).isEqualTo("Business");
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", ARTS)).isZero();
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", BUSINESS)).isEqualTo(2);
    }

    @Test
    void movingUnderItselfOrADescendantIsRefused() {
        assertThatThrownBy(() -> admin.move(MUSIC, GUITAR)).isInstanceOf(Refusal.class);
        assertThatThrownBy(() -> admin.move(MUSIC, MUSIC)).isInstanceOf(Refusal.class);

        assertThat(text("SELECT id_path FROM categories WHERE id = ?", GUITAR)).isEqualTo("/1/2/3/");
    }

    @Test
    void newSubcategoryInheritsPathAndTop() {
        var change = admin.addCategory(MUSIC, "Bass Guitar");

        assertThat(text("SELECT path FROM categories WHERE id = ?", change.categoryId()))
                .isEqualTo("Arts › Music › Bass Guitar");
        assertThat(text("SELECT id_path FROM categories WHERE id = ?", change.categoryId()))
                .isEqualTo("/1/2/" + change.categoryId() + "/");
        assertThat(text("SELECT slug FROM categories WHERE id = ?", change.categoryId())).isEqualTo("bass-guitar");
        assertThat(text("SELECT top FROM categories WHERE id = ?", change.categoryId())).isEqualTo("Arts");
    }

    @Test
    void deletingACategoryWithChildrenIsRefused() {
        assertThatThrownBy(() -> admin.deleteCategory(MUSIC))
                .isInstanceOf(Refusal.class)
                .hasMessageContaining("subcategories");

        assertThat(number("SELECT COUNT(*) FROM categories")).isEqualTo(4);
    }

    @Test
    void deletingALeafCascadesItsLinksAndLowersAncestors() {
        var change = admin.deleteCategory(GUITAR);

        assertThat(change.rows()).isEqualTo(2);
        assertThat(number("SELECT COUNT(*) FROM links")).isZero();
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", ARTS)).isZero();
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", MUSIC)).isZero();
    }

    private LinkChange edit(long link, Long category, LinkStatus status) {
        var title = text("SELECT title FROM links WHERE id = ?", link);
        var description = text("SELECT description FROM links WHERE id = ?", link);

        return admin.editLink(link, new LinkDraft(category, "https://edited.example", title, description, status));
    }

    private void assertCounts(long arts, long music, long guitar) {
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", ARTS)).isEqualTo(arts);
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", MUSIC)).isEqualTo(music);
        assertThat(number("SELECT subtree_count FROM categories WHERE id = ?", GUITAR)).isEqualTo(guitar);
    }
}
