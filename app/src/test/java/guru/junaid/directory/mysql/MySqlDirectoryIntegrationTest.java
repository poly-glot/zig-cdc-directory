package guru.junaid.directory.mysql;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static guru.junaid.directory.mysql.MySqlFixture.category;
import static guru.junaid.directory.mysql.MySqlFixture.fillGuitar;
import static guru.junaid.directory.mysql.MySqlFixture.link;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Crumb;
import guru.junaid.directory.catalog.SearchMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MySqlDirectoryIntegrationTest extends MySqlTest {

    @Autowired
    MySqlDirectory directory;

    @Test
    void keywordSearchReturnsApprovedLinksWithTheirPath() {
        var found = directory.search("slide", SearchMode.KEYWORD, Optional.empty(), 1);

        assertThat(found.hits()).extracting(hit -> hit.link().title())
                .containsExactlyInAnyOrder("Slide Guitar Primer", "Open Tunings Handbook");
        assertThat(found.hits()).extracting(hit -> hit.categoryPath()).containsOnly("Arts › Music › Guitar");
        assertThat(found.total()).isEqualTo(2);
        assertThat(found.pages()).isEqualTo(1);
        assertThat(found.facets()).isEmpty();
    }

    @Test
    void keywordSearchPutsTheLinkThatSaysTheWordMostOftenFirstAndGoesOnFromThere() {
        for (var times = 1; times <= 13; times++) {
            link(jdbc, 100 + times, GUITAR, "Theremin ".repeat(times), "", "approved");
        }

        assertThat(thereminIds(1)).containsExactly(113L, 112L, 111L, 110L, 109L, 108L, 107L, 106L, 105L, 104L);
        assertThat(thereminIds(2)).containsExactly(103L, 102L, 101L);
    }

    @Test
    void keywordSearchCountsAndPagesNoFurtherThanAThousandLinks() {
        fillGuitar(jdbc);

        var last = directory.search("filler", SearchMode.KEYWORD, Optional.empty(), Integer.MAX_VALUE);

        assertThat(last.total()).isEqualTo(1001);
        assertThat(last.pages()).isEqualTo(100);
        assertThat(last.page()).isEqualTo(100);
        assertThat(last.hits()).hasSize(10);
    }

    @Test
    void keywordSearchHonoursTheTopFilter() {
        assertThat(directory.search("slide", SearchMode.KEYWORD, Optional.of("Arts"), 1).total()).isEqualTo(2);
        assertThat(directory.search("slide", SearchMode.KEYWORD, Optional.of("Business"), 1).total()).isZero();
    }

    @Test
    void otherModesAreRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> directory.search("slide", SearchMode.HYBRID, Optional.empty(), 1));
    }

    @Test
    void aCategoryListsItsOwnLinksFirstAndThenItsSubtreeInPathOrder() {
        category(jdbc, 5, MUSIC, "Banjo", "Arts › Music › Banjo", "/1/2/5/", "Arts", 1, 1);
        link(jdbc, 21, MUSIC, "Own link", "", "approved");
        link(jdbc, 20, 5, "Banjo link", "", "approved");
        jdbc.sql("UPDATE categories SET subtree_count = 4 WHERE id = 2").update();

        assertThat(directory.category(MUSIC, 1).orElseThrow().links())
                .extracting(hit -> hit.link().id() + " " + hit.categoryPath())
                .containsExactly("21 Arts › Music", "20 Arts › Music › Banjo",
                        "11 Arts › Music › Guitar", "12 Arts › Music › Guitar");
    }

    @Test
    void aSiblingWhosePathOnlyLooksAlikeIsNotListed() {
        category(jdbc, 5, ARTS, "Mus_c", "Arts › Mus_c", "/1/5/", "Arts", 0, 0);
        category(jdbc, 6, ARTS, "Music Theory", "Arts › Music Theory", "/1/6/", "Arts", 1, 1);
        link(jdbc, 20, 6, "Theory", "", "approved");

        assertThat(directory.category(MUSIC, 1).orElseThrow().links()).extracting(hit -> hit.link().id()).containsExactly(11L, 12L);
        assertThat(directory.category(5, 1).orElseThrow().links()).isEmpty();
    }

    @Test
    void subcategoriesWithAccentsStandBesideTheirPlainLetter() {
        category(jdbc, 5, BUSINESS, "Zoo", "Business › Zoo", "/4/5/", "Business", 0, 0);
        category(jdbc, 6, BUSINESS, "Élan", "Business › Élan", "/4/6/", "Business", 0, 0);
        category(jdbc, 7, BUSINESS, "Farm", "Business › Farm", "/4/7/", "Business", 0, 0);

        assertThat(directory.children(BUSINESS)).extracting(Category::name).containsExactly("Élan", "Farm", "Zoo");
    }

    @Test
    void theListEndsAtTenThousandLinks() {
        fillGuitar(jdbc);

        var last = directory.category(ARTS, Integer.MAX_VALUE).orElseThrow();

        assertThat(last.page()).isEqualTo(400);
        assertThat(last.pages()).isEqualTo(400);
        assertThat(last.links()).hasSize(25);
        assertThat(last.links().getLast().link().id()).isEqualTo(1000 + 9_997);
    }

    @Test
    void categoryPageShowsApprovedLinksCrumbsAndChildren() {
        var guitar = directory.category(GUITAR, 1).orElseThrow();

        assertThat(guitar.links()).extracting(hit -> hit.link().id()).containsExactly(11L, 12L);
        assertThat(guitar.crumbs()).extracting(Crumb::name).containsExactly("Arts", "Music");
        assertThat(directory.category(ARTS, 9).orElseThrow().children()).extracting(Category::name)
                .containsExactly("Music");
        assertThat(directory.category(999, 1)).isEmpty();
        assertThat(directory.topCategories()).extracting(Category::name).containsExactly("Arts", "Business");
    }

    private List<Long> thereminIds(int page) {
        return directory.search("theremin", SearchMode.KEYWORD, Optional.empty(), page).hits().stream()
                .map(hit -> hit.link().id())
                .toList();
    }
}
