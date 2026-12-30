package guru.junaid.directory.search;

import static guru.junaid.directory.catalog.SearchMode.HYBRID;
import static guru.junaid.directory.catalog.SearchMode.KEYWORD;
import static guru.junaid.directory.catalog.SearchMode.SEMANTIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.CategoryPage;
import guru.junaid.directory.catalog.Crumb;
import guru.junaid.directory.catalog.Facet;
import guru.junaid.directory.catalog.Link;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.SearchHit;
import guru.junaid.directory.catalog.SearchMode;
import guru.junaid.directory.catalog.SearchPage;
import guru.junaid.directory.catalog.Store;
import guru.junaid.directory.catalog.TextEmbedder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.elasticsearch.test.autoconfigure.DataElasticsearchTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@DataElasticsearchTest
@Import({ElasticsearchDirectory.class, OnnxTextEmbedder.class})
@TestInstance(Lifecycle.PER_CLASS)
class ElasticsearchDirectoryIntegrationTest {

    private static final Optional<String> EVERYWHERE = Optional.empty();
    private static final long ORIGAMI = 7701;
    private static final long CRAFTS = 27;

    private static final SeededElasticsearch SERVER = new SeededElasticsearch();

    @Autowired
    private ElasticsearchDirectory directory;

    @Autowired
    private ElasticsearchOperations operations;

    @Autowired
    private TextEmbedder embedder;

    @DynamicPropertySource
    static void connectAsReader(DynamicPropertyRegistry registry) {
        SERVER.start();

        registry.add("EMBEDDING_MODEL_DIR", TestModel::directory);
        registry.add("spring.elasticsearch.password", () -> SeededElasticsearch.PASSWORD);
        registry.add("spring.elasticsearch.uris", SERVER::url);
        registry.add("spring.elasticsearch.username", () -> SeededElasticsearch.READER);
    }

    @BeforeAll
    void seed() throws Exception {
        SERVER.seed(embedder);
    }

    @AfterAll
    void stop() {
        SERVER.close();
    }

    @Test
    void theApplicationsCredentialsCannotWriteOrCreateAnIndex() {
        var links = IndexCoordinates.of("links");
        var unknown = IndexCoordinates.of("invented");

        assertThatThrownBy(() -> operations.delete("1", links)).hasStackTraceContaining("security_exception");
        assertThatThrownBy(() -> operations.indexOps(unknown).create()).hasStackTraceContaining("security_exception");
    }

    @Test
    void itOffersEveryModeFromElasticsearch() {
        assertThat(directory.store()).isEqualTo(Store.ELASTICSEARCH);
        assertThat(directory.modes()).containsExactlyInAnyOrder(SearchMode.values());
    }

    @Test
    void topCategoriesHaveNoParentAndComeInNameOrder() {
        assertThat(directory.topCategories())
                .allMatch(category -> category.parentId() == null)
                .extracting(Category::name)
                .containsExactly("Arts", "Computers", "Games", "Home", "News", "Recreation", "Science", "Shopping", "Society", "Sports");
    }

    @Test
    void aCategoryPageHoldsItsAncestorsAndOneFullPageOfLinks() {
        CategoryPage origami = directory.category(ORIGAMI, 1).orElseThrow();

        assertThat(origami.category()).isEqualTo(new Category(
                ORIGAMI, 685L, "Origami", "origami", "Arts › Crafts › Paper › Origami", "Arts", 38, 38));
        assertThat(origami.crumbs()).containsExactly(new Crumb(3, "Arts"), new Crumb(CRAFTS, "Crafts"), new Crumb(685, "Paper"));
        assertThat(origami.children()).isEmpty();
        assertThat(origami.links()).hasSize(25).allMatch(hit -> hit.link().categoryId() == ORIGAMI && hit.link().status() == LinkStatus.APPROVED);
        assertThat(origami.pages()).isEqualTo(2);
    }

    @Test
    void theLinksOfACategoryContinueOnTheNextPageInIdOrder() {
        List<Long> ids = new ArrayList<>();
        ids.addAll(linkIds(ORIGAMI, 1));
        ids.addAll(linkIds(ORIGAMI, 2));

        assertThat(ids).hasSize(38).doesNotHaveDuplicates().isSorted();
        assertThat(directory.category(ORIGAMI, 0).orElseThrow().page()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 400, Integer.MAX_VALUE})
    void aCategoryPagePastTheEndIsTheLastPage(int page) {
        assertThat(directory.category(ORIGAMI, 2).orElseThrow().page()).isEqualTo(2);
        assertThat(directory.category(ORIGAMI, page)).isEqualTo(directory.category(ORIGAMI, 2));
    }

    @Test
    void aBranchListsItsChildrenAndEveryLinkUnderIt() {
        CategoryPage arts = directory.category(3, 1).orElseThrow();

        assertThat(arts.crumbs()).isEmpty();
        assertThat(arts.children()).extracting(Category::name).containsExactly("Crafts", "Music");
        assertThat(arts.links()).hasSize(25).extracting(SearchHit::categoryPath).allMatch(path -> path.startsWith("Arts › ")).isSorted();
        assertThat(arts.pages()).isEqualTo(Math.ceilDiv(arts.category().subtreeCount(), 25));
    }

    @Test
    void anUnknownCategoryIsAbsent() {
        assertThat(directory.category(999_999_999, 1)).isEmpty();
    }

    @Test
    void keywordSearchFindsWordsAcrossTheCategoryPathAndTheText() {
        SearchPage found = directory.search("origami diagrams", KEYWORD, EVERYWHERE, 1);

        assertThat(found.total()).isGreaterThan(10);
        assertThat(found.hits()).hasSize(10).allMatch(hit -> hit.categoryPath().equals("Arts › Crafts › Paper › Origami"));
        assertThat(found.facets()).containsExactly(new Facet("Arts", found.total()));
    }

    @Test
    void keywordSearchCountsEveryMatchExactly() {
        SearchPage found = directory.search("marathon", KEYWORD, EVERYWHERE, 1);

        assertThat(found.total()).isEqualTo(34);
        assertThat(found.pages()).isEqualTo(4);
        assertThat(directory.search("zyzzyva", KEYWORD, EVERYWHERE, 1))
                .isEqualTo(new SearchPage(List.of(), 0, List.of(), 1, 1))
                .isEqualTo(directory.search("zyzzyva", KEYWORD, EVERYWHERE, 400));
    }

    @ParameterizedTest
    @CsvSource({
        "how to fold paper animals, Arts › Crafts › Paper › Origami",
        "succulent houseplants that need little water, Home › Gardening › Plants › Cacti and Succulents",
        "keeping buildings standing when the ground shakes, Science › Technology › Structural Engineering › Earthquake Engineering",
        "will it rain tomorrow, News › Weather",
        "generate a parser from a grammar, Computers › Programming › Compilers › Lexer and Parser Generators"
    })
    void semanticSearchFindsTheMeaningWithoutTheWords(String text, String categoryPath) {
        assertThat(directory.search(text, SEMANTIC, EVERYWHERE, 1).hits())
                .hasSize(10)
                .allMatch(hit -> hit.categoryPath().equals(categoryPath));
    }

    @Test
    void semanticSearchCountsTheHundredNearestLinks() {
        SearchPage found = directory.search("how to fold paper animals", SEMANTIC, EVERYWHERE, 1);

        assertThat(found.total()).isEqualTo(100);
        assertThat(found.pages()).isEqualTo(10);
        assertThat(countedByFacets(found)).isEqualTo(100);
    }

    @Test
    void hybridSearchHoldsTheLinksOfBothRankingsOnce() {
        SearchPage keyword = directory.search("coffee roasting", KEYWORD, EVERYWHERE, 1);
        SearchPage hybrid = directory.search("coffee roasting", HYBRID, EVERYWHERE, 1);

        assertThat(hybrid.total()).isBetween(100L, 100 + keyword.total());
        assertThat(countedByFacets(hybrid)).isEqualTo(hybrid.total());
        assertThat(everyId("coffee roasting", HYBRID, hybrid.pages())).hasSize((int) hybrid.total()).doesNotHaveDuplicates()
                .containsAll(everyId("coffee roasting", KEYWORD, keyword.pages()));
    }

    @Test
    void hybridSearchIgnoresLinksThatShareOnlySomeWordsOfASentence() {
        String sentence = "how to fold paper animals";

        assertThat(directory.search(sentence, KEYWORD, EVERYWHERE, 1).total()).isPositive();
        assertThat(directory.search(sentence, HYBRID, EVERYWHERE, 1))
                .isEqualTo(directory.search(sentence, SEMANTIC, EVERYWHERE, 1));
    }

    @Test
    void hybridSearchLeadsWithALinkThatHoldsEveryWordOfALongQuery() {
        assertThat(directory.search("fold mailable letters and envelopes", HYBRID, EVERYWHERE, 1).hits())
                .first()
                .extracting(hit -> hit.link().title())
                .isEqualTo("Envelope and Letterfolding");
    }

    @Test
    void hybridSearchStillAnswersWhenNoWordMatches() {
        assertThat(directory.search("zyzzyva", KEYWORD, EVERYWHERE, 1).hits()).isEmpty();
        assertThat(directory.search("zyzzyva", HYBRID, EVERYWHERE, 1).total()).isEqualTo(100);
    }

    @ParameterizedTest
    @EnumSource(SearchMode.class)
    void narrowingToATopCategoryGivesExactlyItsFacetCount(SearchMode mode) {
        SearchPage everywhere = directory.search("baking", mode, EVERYWHERE, 1);

        assertThat(everywhere.facets()).extracting(Facet::top).contains("Home", "Shopping");

        for (Facet facet : everywhere.facets()) {
            SearchPage narrowed = directory.search("baking", mode, Optional.of(facet.top()), 1);

            assertThat(narrowed.total()).isEqualTo(facet.count());
            assertThat(narrowed.facets()).isEqualTo(everywhere.facets());
            assertThat(narrowed.hits()).isNotEmpty().allMatch(hit -> hit.categoryPath().startsWith(facet.top()));
        }
    }

    @ParameterizedTest
    @EnumSource(SearchMode.class)
    void pagesDoNotOverlapAndPastTheEndIsTheLastPage(SearchMode mode) {
        SearchPage first = directory.search("coffee", mode, EVERYWHERE, 1);
        SearchPage last = directory.search("coffee", mode, EVERYWHERE, first.pages());

        assertThat(everyId("coffee", mode, first.pages())).hasSize((int) first.total()).doesNotHaveDuplicates();
        assertThat(last.page()).isEqualTo(first.pages()).isGreaterThan(1);
        assertThat(last.hits()).isNotEmpty();
        assertThat(directory.search("coffee", mode, EVERYWHERE, first.pages() + 1)).isEqualTo(last);
        assertThat(directory.search("coffee", mode, EVERYWHERE, Integer.MAX_VALUE)).isEqualTo(last);
        assertThat(directory.search("coffee", mode, EVERYWHERE, -1).hits()).isEqualTo(first.hits());
    }

    @ParameterizedTest
    @EnumSource(SearchMode.class)
    void blankTextFindsNothing(SearchMode mode) {
        assertThat(directory.search("  ", mode, EVERYWHERE, 400)).isEqualTo(new SearchPage(List.of(), 0, List.of(), 1, 1));
    }

    private List<Long> linkIds(long category, int page) {
        return directory.category(category, page).orElseThrow().links().stream().map(SearchHit::link).map(Link::id).toList();
    }

    private List<Long> everyId(String text, SearchMode mode, int pages) {
        List<Long> ids = new ArrayList<>();

        for (int page = 1; page <= pages; page++) {
            directory.search(text, mode, EVERYWHERE, page).hits().stream()
                    .map(SearchHit::link)
                    .map(Link::id)
                    .forEach(ids::add);
        }

        return ids;
    }

    private static long countedByFacets(SearchPage page) {
        return page.facets().stream().mapToLong(Facet::count).sum();
    }
}
