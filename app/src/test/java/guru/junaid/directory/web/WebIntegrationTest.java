package guru.junaid.directory.web;

import static guru.junaid.directory.mysql.MySqlFixture.ARTS;
import static guru.junaid.directory.mysql.MySqlFixture.BUSINESS;
import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static guru.junaid.directory.mysql.MySqlFixture.fillGuitar;
import static guru.junaid.directory.mysql.MySqlFixture.seed;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.SearchMode;
import guru.junaid.directory.mysql.CatalogAdmin;
import guru.junaid.directory.mysql.MySqlFixture;
import guru.junaid.directory.web.FakeElasticsearch.Asked;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes = WebIntegrationTest.App.class)
@AutoConfigureMockMvc
class WebIntegrationTest {

    private static final Cookie MYSQL = new Cookie("__session", "mysql");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FakeProof proof;

    @Autowired
    FakeElasticsearch elasticsearch;

    @Autowired
    PlatformTransactionManager transactions;

    @BeforeEach
    void reset() {
        seed(jdbc);
        elasticsearch.reset();
        proof.reset();
    }

    @Test
    void homeAnswersFromElasticsearchByDefault() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<!doctype html>")))
                .andExpect(content().string(containsString("data-store=\"elasticsearch\"")))
                .andExpect(content().string(containsString("Elasticsearch answered in")))
                .andExpect(content().string(containsString("Fake Arts")))
                .andExpect(content().string(containsString("Fake Music")));
    }

    @Test
    void homeAnswersFromMySqlWhenTheCookieSaysSo() throws Exception {
        mvc.perform(get("/").cookie(MYSQL))
                .andExpect(content().string(containsString("MySQL answered in")))
                .andExpect(content().string(containsString(">Arts<")))
                .andExpect(content().string(containsString(">Music<")))
                .andExpect(content().string(containsString("2 links")))
                .andExpect(content().string(containsString("Search 2 links")));
    }

    @Test
    void everyCrawlerIsToldToStayOut() throws Exception {
        mvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(content().string("User-agent: *\nDisallow: /\n"));
    }

    @Test
    void underscoresInCategoryNamesShowAsSpacesOnMySql() throws Exception {
        send("/admin/categories/2/rename", "{\"name\":\"Folk_Music\"}").andExpect(status().isOk());

        for (var page : new String[] {"/", "/category/1", "/category/3", "/search?q=slide", "/admin?category=3"}) {
            mvc.perform(get(page).cookie(MYSQL))
                    .andExpect(content().string(containsString("Folk Music")))
                    .andExpect(content().string(not(containsString("Folk_Music"))));
        }

        mvc.perform(get("/admin/desk/{id}", MUSIC))
                .andExpect(content().string(containsString("data-name=\"Folk_Music\"")))
                .andExpect(content().string(containsString(">Folk Music</h1>")));
        mvc.perform(get("/admin/parents").param("q", "Folk").param("moving", "4"))
                .andExpect(content().string(containsString("Arts › Folk Music</option>")));
    }

    @Test
    void underscoresInCategoryNamesShowAsSpacesOnElasticsearch() throws Exception {
        for (var page : new String[] {"/", "/category/1", "/category/2"}) {
            mvc.perform(get(page))
                    .andExpect(content().string(containsString("Fake Music")))
                    .andExpect(content().string(not(containsString("Fake_Music"))));
        }
    }

    @Test
    void adminFindsCategoriesWhetherASpaceOrAnUnderscoreIsTyped() throws Exception {
        send("/admin/categories/2/rename", "{\"name\":\"Folk_Music\"}").andExpect(status().isOk());

        for (var typed : new String[] {"folk music", "Folk_Mu"}) {
            mvc.perform(get("/admin/find/categories").param("q", typed))
                    .andExpect(content().string(containsString(">Folk Music</button>")));
            mvc.perform(get("/admin/parents").param("q", typed).param("moving", "4"))
                    .andExpect(content().string(containsString("Arts › Folk Music</option>")));
        }

        jdbc.sql("UPDATE categories SET name = 'Folk-Music' WHERE id = 2").update();

        mvc.perform(get("/admin/find/categories").param("q", "Folk Music"))
                .andExpect(content().string(not(containsString("</button>"))));
        mvc.perform(get("/admin/parents").param("q", "%").param("moving", "4"))
                .andExpect(content().string(not(containsString("<option"))));
    }

    @Test
    void everyStylesheetAndModuleIsServedUnderAContentHash() throws Exception {
        var admin = mvc.perform(get("/admin")).andReturn().getResponse().getContentAsString(UTF_8);
        var home = mvc.perform(get("/")).andReturn().getResponse().getContentAsString(UTF_8);
        var page = (admin + home).replace("\\/", "/");

        for (var folder : new String[] {"css", "js"}) {
            for (var file : new PathMatchingResourcePatternResolver().getResources("classpath:static/" + folder + "/*")) {
                var name = file.getFilename();
                var dot = name.lastIndexOf('.');
                var hashed = Pattern.compile("/" + folder + "/" + name.substring(0, dot) + "-[0-9a-f]{32}" + name.substring(dot));

                if (!name.equals("search.css")) {
                    var url = hashed.matcher(page);

                    assertThat(url.find()).as(name).isTrue();
                    mvc.perform(get(url.group())).andExpect(status().isOk());
                }
            }
        }
    }

    @Test
    void everyNameOnAHomeTileIsItsOwnLinkOnBothStores() throws Exception {
        mvc.perform(get("/").cookie(MYSQL))
                .andExpect(content().string(containsString("class=\"category__name\" href=\"/category/" + ARTS + "\">")))
                .andExpect(content().string(containsString("class=\"category__sub\" href=\"/category/" + MUSIC + "\">Music</a>")))
                .andExpect(content().string(not(containsString("<a class=\"category\""))));
        mvc.perform(get("/"))
                .andExpect(content().string(containsString("class=\"category__name\" href=\"/category/1\">")))
                .andExpect(content().string(containsString("class=\"category__sub\" href=\"/category/2\">Fake Music</a>")))
                .andExpect(content().string(not(containsString("<a class=\"category\""))));
    }

    @Test
    void aRunningRebuildIsAnsweredByMySql() throws Exception {
        proof.startRebuild();

        mvc.perform(get("/"))
                .andExpect(content().string(containsString("MySQL answered in")))
                .andExpect(content().string(containsString("Rebuild running, so MySQL is answering")));
    }

    @Test
    void aFailedRebuildKeepsMySqlAnsweringAndShowsNoAgreement() throws Exception {
        proof.measure();
        proof.fail();

        mvc.perform(get("/"))
                .andExpect(content().string(containsString("MySQL answered in")))
                .andExpect(content().string(containsString("The search index is not complete, so MySQL is answering")));
        mvc.perform(get("/").cookie(MYSQL)).andExpect(content().string(not(containsString("The search index is not complete"))));
        mvc.perform(get("/proof"))
                .andExpect(jsonPath("$.inSync").isEmpty())
                .andExpect(jsonPath("$.mysql").value("–"));
        mvc.perform(get("/admin/rebuild")).andExpect(jsonPath("$.proof.checksums").value("Checksums –"));
    }

    @Test
    void categoryPageOnBothStores() throws Exception {
        mvc.perform(get("/category/{id}", GUITAR).cookie(MYSQL))
                .andExpect(content().string(containsString("Slide Guitar Primer")))
                .andExpect(content().string(containsString("11.example</p>")))
                .andExpect(content().string(containsString(">Music</a>")))
                .andExpect(content().string(not(containsString("Pending Luthier"))));
        mvc.perform(get("/category/{id}", MUSIC))
                .andExpect(content().string(containsString("Fake link")));
        mvc.perform(get("/category/{id}", ARTS))
                .andExpect(content().string(containsString("Page 1 of 3")));
        mvc.perform(get("/category/{id}", 999).cookie(MYSQL)).andExpect(status().isNotFound());
        mvc.perform(get("/category/{id}", FakeElasticsearch.MISSING)).andExpect(status().isNotFound());
    }

    @Test
    void aCategoryPageListsTheLinksOfItsSubcategoriesOnBothStores() throws Exception {
        mvc.perform(get("/category/{id}", ARTS).cookie(MYSQL))
                .andExpect(content().string(containsString(">2 links<")))
                .andExpect(content().string(containsString("Slide Guitar Primer")))
                .andExpect(content().string(containsString("class=\"group__place\" href=\"/category/3\">")))
                .andExpect(content().string(not(containsString("Pending Luthier"))));
        mvc.perform(get("/category/{id}", GUITAR).cookie(MYSQL))
                .andExpect(content().string(not(containsString("group__path"))))
                .andExpect(content().string(not(containsString("class=\"paging\""))));

        mvc.perform(get("/category/{id}", ARTS))
                .andExpect(content().string(containsString(">9 links<")))
                .andExpect(content().string(containsString("class=\"group__place\" href=\"/category/2\">")));
        mvc.perform(get("/category/{id}", MUSIC)).andExpect(content().string(not(containsString("group__path"))));
    }

    @Test
    void moreThanSixSubcategoriesCanBeShownAllAtOnceOnBothPages() throws Exception {
        IntStream.range(100, 106).forEach(id -> subcategory(id, "Trade " + id, id));

        for (var page : new String[] {"/category/4", "/admin/desk/4"}) {
            mvc.perform(get(page).cookie(MYSQL)).andExpect(content().string(not(containsString("<details"))));
        }

        subcategory(106, "Trade 106", 106);

        for (var page : new String[] {"/category/4", "/admin/desk/4"}) {
            mvc.perform(get(page).cookie(MYSQL))
                    .andExpect(content().string(containsString(">Show all 7 subcategories<")))
                    .andExpect(content().string(containsString(">Show fewer<")));
        }
    }

    @Test
    void theIndexIsAlphabeticalWithTheCountOfEachSubcategory() throws Exception {
        subcategory(100, "Zoo_Keeping", 9000);
        subcategory(101, "Accounting", 2);

        for (var address : new String[] {"/category/4", "/admin/desk/4"}) {
            var page = mvc.perform(get(address).cookie(MYSQL))
                    .andExpect(content().string(containsString(">9,000</span>")))
                    .andReturn().getResponse().getContentAsString(UTF_8);

            assertThat(page.indexOf(">Accounting</span>")).isPositive().isLessThan(page.indexOf(">Zoo Keeping</span>"));
        }
    }

    @Test
    void theAdminOrdersSubcategoriesAsTheSiteDoes() throws Exception {
        subcategory(100, "Music Theory", 1);
        subcategory(101, "Musicians", 1);

        for (var address : new String[] {"/category/4", "/admin/desk/4"}) {
            var page = mvc.perform(get(address).cookie(MYSQL)).andReturn().getResponse().getContentAsString(UTF_8);

            assertThat(page).as(address).containsSubsequence("index__name\">Musicians<", "index__name\">Music Theory<");
        }
    }

    @Test
    void pastFortySubcategoriesTheSmallestAreHeldBackOnBothStores() throws Exception {
        IntStream.range(100, 142).forEach(id -> subcategory(id, "Trade " + id, id));

        for (var address : new String[] {"/category/4", "/admin/desk/4"}) {
            var page = mvc.perform(get(address).cookie(MYSQL)).andReturn().getResponse().getContentAsString(UTF_8);

            assertThat(heldBack(page)).containsExactly("Trade 100", "Trade 101");
        }

        var page = mvc.perform(get("/category/{id}", 9)).andReturn().getResponse().getContentAsString(UTF_8);

        assertThat(heldBack(page)).containsExactly("Fake 100", "Fake 101");
    }

    @Test
    void eachPathHeadsItsGroupOnceAndAgainOnTheNextPageOnBothStores() throws Exception {
        var guitar = "class=\"group__place\" href=\"/category/3\">";
        var music = "class=\"group__place\" href=\"/category/2\">";

        jdbc.sql("INSERT INTO links (id, category_id, url, title, status) VALUES (20, 2, 'u', 'Music Hall', 'approved')").update();

        var page = mvc.perform(get("/category/{id}", ARTS).cookie(MYSQL)).andReturn().getResponse().getContentAsString(UTF_8);

        assertThat(page.split("class=\"group__path\"", -1)).hasSize(3);
        assertThat(page.indexOf(music)).isPositive().isLessThan(page.indexOf(guitar));

        fillGuitar(jdbc);

        mvc.perform(get("/category/{id}", ARTS).param("page", "2").cookie(MYSQL))
                .andExpect(content().string(containsString(guitar)));
        mvc.perform(get("/category/{id}", ARTS).param("page", "2"))
                .andExpect(content().string(containsString(music)));
    }

    @Test
    void aListCutShortSaysSoOnBothPages() throws Exception {
        var end = "Showing the first 10,000 links. Open a subcategory to see the rest.";
        mvc.perform(get("/category/{id}", ARTS).cookie(MYSQL)).andExpect(content().string(not(containsString("Showing the first"))));
        mvc.perform(get("/admin/desk/{id}", ARTS)).andExpect(content().string(not(containsString("Showing the first"))));

        fillGuitar(jdbc);

        mvc.perform(get("/category/{id}", ARTS).param("page", "401").cookie(MYSQL))
                .andExpect(content().string(containsString("Page 400 of 400")))
                .andExpect(content().string(containsString(end)));
        mvc.perform(get("/admin/desk/{id}", ARTS).param("page", "401"))
                .andExpect(content().string(containsString("Page 400 of 400")))
                .andExpect(content().string(containsString(">10,002 links<")))
                .andExpect(content().string(containsString(end)));
        mvc.perform(get("/admin/desk/{id}", GUITAR))
                .andExpect(content().string(containsString(">Showing the first 10,000 links.<")));
    }

    @Test
    void searchOnElasticsearchOffersEveryModeAndFacets() throws Exception {
        mvc.perform(get("/search").param("q", "slide"))
                .andExpect(content().string(containsString("value=\"hybrid\" aria-pressed=\"true\"")))
                .andExpect(content().string(containsString("1,930 links from the best keyword and closest matches")))
                .andExpect(content().string(containsString("class=\"facet__toggle\"")))
                .andExpect(content().string(not(containsString("MySQL has no semantic search"))));
        assertThat(elasticsearch.asked()).isEqualTo(new Asked("slide", SearchMode.HYBRID, Optional.empty(), 1));

        mvc.perform(get("/search").param("q", "slide").param("mode", "semantic"))
                .andExpect(content().string(containsString("value=\"semantic\" aria-pressed=\"true\"")))
                .andExpect(content().string(containsString("The 1,930 closest links")));
        assertThat(elasticsearch.asked()).isEqualTo(new Asked("slide", SearchMode.SEMANTIC, Optional.empty(), 1));

        mvc.perform(get("/search").param("q", "slide").param("mode", "keyword").param("page", "2"))
                .andExpect(content().string(containsString("1,930 results")));
        assertThat(elasticsearch.asked()).isEqualTo(new Asked("slide", SearchMode.KEYWORD, Optional.empty(), 2));
    }

    @Test
    void aChosenFacetNarrowsTheSearchAndIsShownAsChosen() throws Exception {
        var facet = "class=\"facet__toggle\" name=\"top\" value=\"%s\" aria-pressed=\"%s\"";

        mvc.perform(get("/search").param("q", "slide"))
                .andExpect(content().string(containsString(facet.formatted("Arts", false))));
        mvc.perform(get("/search").param("q", "slide").param("top", "Arts"))
                .andExpect(content().string(containsString(facet.formatted("", true))));
        assertThat(elasticsearch.asked().top()).contains("Arts");
    }

    @Test
    void searchResultsAreCardsThatSayWhereEachLinkIsFiledOnBothStores() throws Exception {
        var mysql = mvc.perform(get("/search").param("q", "slide").cookie(MYSQL)).andReturn().getResponse().getContentAsString(UTF_8);
        var elasticsearch = mvc.perform(get("/search").param("q", "slide")).andReturn().getResponse().getContentAsString(UTF_8);

        assertThat(mysql).containsSubsequence(
                "class=\"card__title\"", "class=\"card__text\"",
                "class=\"card__place\" href=\"/category/3\"", "Arts › Music › Guitar</bdi>",
                "class=\"card__address\"");
        assertThat(elasticsearch).containsSubsequence(
                "class=\"card__title\"", "class=\"card__text\"",
                "class=\"card__place\" href=\"/category/2\"", "Fake Arts</bdi>",
                "class=\"card__address\"");
    }

    @Test
    void searchOnMySqlIsKeywordOnly() throws Exception {
        mvc.perform(get("/search").param("q", "slide").param("mode", "hybrid").cookie(MYSQL))
                .andExpect(content().string(containsString("value=\"keyword\" aria-pressed=\"true\"")))
                .andExpect(content().string(containsString("value=\"semantic\" aria-pressed=\"false\" disabled=\"disabled\"")))
                .andExpect(content().string(containsString("2 results")))
                .andExpect(content().string(containsString("MySQL has no semantic search or category counts here.")));
        mvc.perform(get("/search")).andExpect(redirectedUrl("/"));
    }

    @Test
    void anUnmanagedConnectorOffersNoRebuildAndRefusesOne() throws Exception {
        mvc.perform(get("/admin")).andExpect(content().string(containsString("data-action=\"rebuild\"")));

        proof.leaveTheConnectorUnmanaged();

        mvc.perform(get("/admin")).andExpect(content().string(not(containsString("data-action=\"rebuild\""))));
        send("/admin/rebuild", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("does not manage the connector")));
        assertThat(proof.rebuild().state()).isEqualTo(RebuildState.IDLE);
    }

    @Test
    void proofShowsDashesUntilMeasured() throws Exception {
        mvc.perform(get("/proof"))
                .andExpect(jsonPath("$.mysql").value("–"))
                .andExpect(jsonPath("$.memory").value("–"))
                .andExpect(jsonPath("$.inSync").isEmpty());

        proof.measure();

        mvc.perform(get("/proof"))
                .andExpect(jsonPath("$.mysql").value("2 links"))
                .andExpect(jsonPath("$.checksums").value("Checksums match"))
                .andExpect(jsonPath("$.memory").value("3.1 MB"))
                .andExpect(jsonPath("$.inSync").value(true));
    }

    @Test
    void adminRendersTreeAndDesk() throws Exception {
        mvc.perform(get("/admin").param("category", "" + GUITAR))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-category=\"3\" aria-current=\"true\"")))
                .andExpect(content().string(containsString("Approve 2 pending")))
                .andExpect(content().string(containsString("Pending Luthier")));
        mvc.perform(get("/admin"))
                .andExpect(content().string(containsString("data-category=\"1\" aria-expanded=\"true\"")))
                .andExpect(content().string(containsString(">Music<")))
                .andExpect(content().string(not(containsString(">Guitar<"))));
    }

    @Test
    void theDeskKeepsLinkWorkAndCategoryWorkInTwoPanels() throws Exception {
        var desk = mvc.perform(get("/admin/desk/{id}", MUSIC)).andReturn().getResponse().getContentAsString(UTF_8);
        var category = desk.indexOf("id=\"panel-category\"");
        var links = desk.substring(desk.indexOf("id=\"panel-links\""), category);

        assertThat(desk).containsSubsequence(
                "role=\"tablist\"", "aria-selected=\"true\">Links", "aria-selected=\"false\" tabindex=\"-1\">Category");
        assertThat(links)
                .containsSubsequence("data-action=\"addLink\"", "data-link=")
                .doesNotContain("data-action=\"rename\"", "data-action=\"deleteCategory\"", "class=\"index__link\"");
        assertThat(desk.substring(category))
                .containsSubsequence(
                        "data-action=\"rename\"", "data-action=\"move\"", "data-action=\"addCategory\"",
                        "data-action=\"deleteCategory\"", "class=\"index__link\"")
                .doesNotContain("data-link=", "data-action=\"addLink\"", "<table");
        mvc.perform(get("/admin/desk/{id}", GUITAR))
                .andExpect(content().string(containsString(">No subcategories.<")))
                .andExpect(content().string(containsString("data-action=\"approve\">Approve 2 pending<")));
    }

    @Test
    void theDeskListsEveryLinkUnderTheCategoryWhateverItsStatus() throws Exception {
        mvc.perform(get("/admin/desk/{id}", ARTS))
                .andExpect(content().string(containsString(">2 links and 3 not approved<")))
                .andExpect(content().string(containsString("Pending Luthier")))
                .andExpect(content().string(containsString("Rejected Slide Spam")))
                .andExpect(content().string(containsString("data-status=\"PENDING\" data-path=\"Arts › Music › Guitar\"")))
                .andExpect(content().string(not(containsString("rowgroup"))))
                .andExpect(content().string(containsString("data-link=\"11\"")))
                .andExpect(content().string(not(containsString("data-action=\"approve\""))));
        mvc.perform(get("/admin/desk/{id}", GUITAR))
                .andExpect(content().string(containsString("Approve 2 pending<")));
    }

    @Test
    void theDeskLeadsDownToTheSubcategoriesAndBackUp() throws Exception {
        var rowOf = "class=\"index__link\" href=\"/admin?category=";
        var crumbTo = "class=\"trail__link\" href=\"/admin?category=";

        mvc.perform(get("/admin/desk/{id}", MUSIC))
                .andExpect(content().string(containsString(crumbTo + ARTS + "\">Arts</a>")))
                .andExpect(content().string(containsString(crumbTo + MUSIC + "\">Music</a>")))
                .andExpect(content().string(containsString(rowOf + GUITAR + "\"")));
        mvc.perform(get("/admin/desk/{id}", GUITAR))
                .andExpect(content().string(containsString(crumbTo + MUSIC + "\">Music</a>")))
                .andExpect(content().string(not(containsString("Subcategories"))));
        mvc.perform(get("/admin").param("category", "" + MUSIC))
                .andExpect(content().string(containsString(rowOf + GUITAR + "\"")));
    }

    @Test
    void theCategoryPageShowsSubcategoriesBeforeLinksOnBothStores() throws Exception {
        for (var store : new String[] {"mysql", "elasticsearch"}) {
            var page = mvc.perform(get("/category/{id}", ARTS).cookie(new Cookie("__session", store)))
                    .andExpect(content().string(containsString("class=\"index__link\" href=\"/category/")))
                    .andReturn().getResponse().getContentAsString(UTF_8);

            assertThat(page.indexOf("index__link")).isLessThan(page.indexOf("class=\"card\""));
        }
    }

    @Test
    void adminLoadsFragmentsOnDemand() throws Exception {
        mvc.perform(get("/admin/tree/{id}", MUSIC)).andExpect(content().string(containsString(">Guitar</button>")));
        mvc.perform(get("/admin/tree").param("open", "" + GUITAR)).andExpect(content().string(containsString(">Guitar</button>")));
        mvc.perform(get("/admin/desk/{id}", GUITAR)).andExpect(content().string(containsString("Slide Guitar Primer")));
        mvc.perform(get("/admin/find/categories").param("q", "Gui")).andExpect(content().string(containsString(">Guitar</button>")));
        mvc.perform(get("/admin/find/categories").param("q", "Mus")).andExpect(content().string(containsString("data-category=\"2\" aria-expanded=\"false\"")));
        mvc.perform(get("/admin/find/links").param("q", "slide gui")).andExpect(content().string(containsString("Slide Guitar Primer")));
        mvc.perform(get("/admin/find/links").param("q", "%")).andExpect(content().string(not(containsString("Slide Guitar"))));
        mvc.perform(get("/admin/parents").param("q", "Bus").param("moving", "" + MUSIC))
                .andExpect(content().string(containsString("value=\"4\"")));
        mvc.perform(get("/admin/parents").param("q", "Gui").param("moving", "" + MUSIC))
                .andExpect(content().string(not(containsString("<option"))));
        mvc.perform(get("/admin/parents").param("q", "Gui").param("moving", ""))
                .andExpect(content().string(containsString("Arts › Music › Guitar</option>")));
        mvc.perform(get("/admin/find/links").param("q", "slide gui"))
                .andExpect(content().string(containsString("data-path=\"Arts › Music › Guitar\"")));
    }

    @Test
    void addEditAndDeleteLink() throws Exception {
        send("/admin/categories/3/links", "{\"url\":\"https://n.example\",\"title\":\"New\",\"description\":\"\"}")
                .andExpect(jsonPath("$.sentence").value("Saved in MySQL. A pending link is not in the search index."));
        send("/admin/links/11", "{\"url\":\"https://11.example\",\"title\":\"Renamed\"}")
                .andExpect(jsonPath("$.sentence").value("1 link updated in 0.09 s."))
                .andExpect(jsonPath("$.acknowledged").value("61 ms"))
                .andExpect(jsonPath("$.events[0]").value("event line"));
        assertThat(jdbc.sql("SELECT description FROM links WHERE id = 11").query(String.class).single())
                .isEqualTo("Lessons for beginners.");
        send("/admin/links/11/delete", "{}")
                .andExpect(jsonPath("$.sentence").value("1 link removed from search in 0.09 s."));
        send("/admin/links/13/delete", "{}")
                .andExpect(jsonPath("$.sentence").value("1 link deleted. It was not in search."));
    }

    @Test
    void anEditSaysWhatItsStatusAndCategoryDidToSearch() throws Exception {
        edit(11, "\"status\":\"REJECTED\"", "1 link removed from search in 0.09 s.");
        edit(11, "\"status\":\"PENDING\"", "Saved in MySQL. A pending link is not in the search index.");
        edit(11, "\"categoryId\":2", "Saved in MySQL under Arts › Music. A pending link is not in the search index.");
        edit(11, "\"status\":\"APPROVED\"", "1 link added to search in 0.09 s.");
        edit(11, "\"categoryId\":3", "1 link moved to Arts › Music › Guitar in 0.09 s.");
        edit(11, "\"status\":\"REJECTED\",\"categoryId\":4", "1 link moved to Business and removed from search in 0.09 s.");
        edit(11, "\"status\":\"APPROVED\",\"categoryId\":3",
                "1 link moved to Arts › Music › Guitar and added to search in 0.09 s.");

        send("/admin/links/11", "{\"url\":\"u\",\"title\":\"t\",\"categoryId\":999}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("That category no longer exists."));
    }

    @Test
    void anEditFromAFormOpenedBeforeTheLinkMovedIsRefused() throws Exception {
        var form = "{\"url\":\"u\",\"title\":\"%s\",\"openedIn\":\"3\"%s}";

        mvc.perform(get("/admin/desk/{id}", ARTS))
                .andExpect(content().string(containsString("data-path=\"Arts › Music › Guitar\" data-filed-in=\"3\"")));
        send("/admin/links/11", form.formatted("First", ",\"categoryId\":4")).andExpect(status().isOk());

        for (var category : new String[] {"", ",\"categoryId\":2"}) {
            send("/admin/links/11", form.formatted("Second", category))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Someone else has just moved this link. Open it again."));
        }

        assertThat(jdbc.sql("SELECT CONCAT(title, ' ', category_id) FROM links WHERE id = 11").query(String.class).single())
                .isEqualTo("First 4");
    }

    @Test
    void anEditWithAnEmptyDescriptionClearsIt() throws Exception {
        send("/admin/links/11", "{\"url\":\"u\",\"title\":\"t\",\"description\":\"\"}").andExpect(status().isOk());

        assertThat(jdbc.sql("SELECT description FROM links WHERE id = 11").query(String.class).single()).isEmpty();
    }

    @Test
    void theLinksTabOffersASelectionAndTheFoundLinksDoNot() throws Exception {
        var desk = mvc.perform(get("/admin/desk/{id}", GUITAR)).andReturn().getResponse().getContentAsString(UTF_8);

        assertThat(desk)
                .containsSubsequence(
                        "class=\"selection\"", "hidden", "data-clear>Clear", "data-action=\"approveLinks\">Approve",
                        "data-action=\"rejectLinks\">Reject", "data-action=\"moveLinks\">Move to…",
                        "action--danger\" type=\"button\" data-action=\"deleteLinks\">Delete", "id=\"panel-category\"")
                .containsSubsequence(
                        "aria-label=\"Select every link on this page\"", "data-link=\"11\"",
                        "aria-label=\"Select Slide Guitar Primer\"");
        mvc.perform(get("/admin/find/links").param("q", "slide gui"))
                .andExpect(content().string(containsString("Slide Guitar Primer")))
                .andExpect(content().string(not(containsString("tick"))));
    }

    @Test
    void selectedLinksAreReviewedMovedAndDeletedAsOneChange() throws Exception {
        bulk("approve", "[11,13,14]", "2 links added to search in 0.09 s.");
        bulk("approve", "[11,13]", "No links needed changing.");
        bulk("reject", "[13,14]", "2 links removed from search in 0.09 s.");
        bulk("reject", "[12,15]", "1 link removed from search in 0.09 s.");
        bulk("move", "[11,12,13],\"categoryId\":\"2\"", "3 links moved to Arts › Music, 1 of which was in search, in 0.09 s.");
        bulk("move", "[11],\"categoryId\":4", "1 link moved to Business in 0.09 s.");
        bulk("move", "[12,13],\"categoryId\":4", "2 links moved to Business in MySQL. None was in search.");
        bulk("delete", "[11]", "1 link deleted in 0.09 s.");
        bulk("delete", "[12]", "1 link deleted in MySQL. It was not in search.");
        bulk("delete", "[13,14,15]", "3 links deleted in MySQL. None was in search.");
    }

    @Test
    void aSelectionThatCannotBeChangedIsRefusedWhole() throws Exception {
        var tooMany = IntStream.range(0, 26).boxed().toList();

        sendSelection("approve", "[]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("links must be selected first"));
        sendSelection("delete", tooMany.toString())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("links can be changed 25 at a time, not more"));
        sendSelection("move", "[11]").andExpect(status().isBadRequest());
        sendSelection("move", "[11],\"categoryId\":999")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("That category no longer exists."));
        sendSelection("reject", "[11,999]")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Someone else has just moved or deleted one of these links. Open the list again."));

        assertThat(jdbc.sql("SELECT status FROM links WHERE id = 11").query(String.class).single()).isEqualTo("approved");
    }

    @Test
    void aSelectionNotSeenInSearchSaysSo() throws Exception {
        proof.silence();

        sendSelection("reject", "[11,12]")
                .andExpect(jsonPath("$.sentence").value("Saved in MySQL. Search could not be checked."))
                .andExpect(jsonPath("$.searchable").value("–"));
    }

    @Test
    void aNewLinkCanBeApprovedAndFiledElsewhere() throws Exception {
        send("/admin/categories/3/links", "{\"url\":\"u\",\"title\":\"t\",\"status\":\"APPROVED\",\"categoryId\":4}")
                .andExpect(jsonPath("$.sentence").value("1 link added to search in 0.09 s."))
                .andExpect(jsonPath("$.select").value(4));
    }

    @Test
    void approveRenameMoveAddAndDeleteCategory() throws Exception {
        send("/admin/categories/3/approve", "{}")
                .andExpect(jsonPath("$.sentence").value("2 links approved in 0.09 s, in one transaction."));
        send("/admin/categories/2/rename", "{\"name\":\"Sound\"}")
                .andExpect(jsonPath("$.sentence").value("9 links renamed in 0.09 s, from one transaction."))
                .andExpect(jsonPath("$.spread").value(true));
        send("/admin/categories/3/rename", "{\"name\":\"Lute\"}")
                .andExpect(jsonPath("$.sentence").value("9 links renamed in 0.09 s, from one row change."));
        send("/admin/categories/3/move", "{\"parentId\":4}")
                .andExpect(jsonPath("$.sentence").value("9 links moved in 0.09 s, from one transaction."));
        send("/admin/categories/4/children", "{\"name\":\"Finance\"}")
                .andExpect(jsonPath("$.sentence").value("1 category added in 0.09 s."));
        send("/admin/categories/3/delete", "{}")
                .andExpect(jsonPath("$.sentence").value("9 links removed from search in 0.09 s, from one transaction."))
                .andExpect(jsonPath("$.select").value(4));
    }

    @Test
    void unmeasuredFiguresAreDashes() throws Exception {
        proof.silence();

        send("/admin/categories/2/rename", "{\"name\":\"Sound\"}")
                .andExpect(jsonPath("$.sentence").value("Saved in MySQL. Search could not be checked."))
                .andExpect(jsonPath("$.read").value("–"))
                .andExpect(jsonPath("$.proof.memory").value("–"));
    }

    @Test
    void refusalsAndBadInputArePlainMessages() throws Exception {
        send("/admin/categories/2/delete", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This category has subcategories. Move or delete them first."));
        send("/admin/categories/2/move", "{\"parentId\":3}").andExpect(status().isConflict());
        send("/admin/categories/2/rename", "{\"name\":\" \"}").andExpect(status().isBadRequest());
        mvc.perform(post("/admin/categories/3/approve")).andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void rebuildStartsAndReportsItsStatus() throws Exception {
        send("/admin/rebuild", "{}")
                .andExpect(jsonPath("$.state").value("running"))
                .andExpect(jsonPath("$.progress").value("1 of – links · – a second"))
                .andExpect(jsonPath("$.proof.mysql").value("–"))
                .andExpect(jsonPath("$.proof.inSync").isEmpty());

        proof.finish();

        mvc.perform(get("/admin/rebuild"))
                .andExpect(jsonPath("$.sentence").value("2 links rebuilt in 5 min 23 s."));
    }

    @Test
    void aChangeThatCrossesAnotherChangeIsStillMade() throws Exception {
        var written = new CountDownLatch(1);
        var requestIsWaiting = new CountDownLatch(1);

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var other = threads.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.sql("UPDATE categories SET slug = 'held' WHERE id IN (1, 4)").update();
                IntStream.range(100, 200).forEach(id -> jdbc
                        .sql("INSERT INTO links (id, category_id, url, title) VALUES (?, 4, 'u', 't')")
                        .param(id)
                        .update());
                written.countDown();
                await(requestIsWaiting);
                jdbc.sql("UPDATE categories SET slug = 'held' WHERE id = 3").update();
            }));

            assertThat(written.await(10, SECONDS)).isTrue();

            var request = threads.submit(() -> send("/admin/categories/3/approve", "{}"));

            assertThatThrownBy(() -> request.get(500, MILLISECONDS)).isInstanceOf(TimeoutException.class);
            requestIsWaiting.countDown();
            other.get(10, SECONDS);

            request.get(10, SECONDS).andExpect(status().isOk());
        }
    }

    @Test
    void aCategoryNameCannotHoldThePathSeparator() throws Exception {
        send("/admin/categories/2/rename", "{\"name\":\"Rock › Roll\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("name cannot contain ›, which separates the levels of a path"));
        send("/admin/categories/2/children", "{\"name\":\"Rock › Roll\"}").andExpect(status().isBadRequest());
    }

    @Test
    void searchAndFindTextIsCappedAt200Characters() throws Exception {
        mvc.perform(get("/search").param("q", "a".repeat(300)))
                .andExpect(content().string(containsString("value=\"" + "a".repeat(200) + "\"")))
                .andExpect(content().string(not(containsString("a".repeat(201)))));

        var padding = " ".repeat(200);

        mvc.perform(get("/admin/find/categories").param("q", "Guitar" + padding + "zzz"))
                .andExpect(content().string(containsString(">Guitar</button>")));
        mvc.perform(get("/admin/find/links").param("q", "Slide Guitar" + padding + "zzz"))
                .andExpect(content().string(containsString("Slide Guitar Primer")));
        mvc.perform(get("/admin/parents").param("q", "Business" + padding + "zzz").param("moving", "3"))
                .andExpect(content().string(containsString("value=\"4\"")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"हिन्दी समाचार", "snake_case guide", "المحضّر", "المحمّدية"})
    void aTitleTypedInFullIsFoundOnTheDeskAndOnMySqlSearch(String title) throws Exception {
        jdbc.sql("INSERT INTO links (category_id, url, title, status) VALUES (3, 'u', ?, 'approved')").param(title).update();

        mvc.perform(get("/admin/find/links").param("q", title))
                .andExpect(content().string(containsString(title + "</a>")));
        mvc.perform(get("/search").param("q", title).cookie(MYSQL))
                .andExpect(content().string(containsString(title + "</a>")));
    }

    @Test
    void linkFindIgnoresWordsInnoDbDoesNotIndex() throws Exception {
        jdbc.sql("INSERT INTO links (category_id, url, title) VALUES (3, 'u', 'The Guardian')").update();

        mvc.perform(get("/admin/find/links").param("q", "The Guardian"))
                .andExpect(content().string(containsString("The Guardian</a>")));
    }

    @Test
    void moveOffersFullPathsInPathOrderAndAcceptsAnId() throws Exception {
        IntStream.range(100, 230).forEach(id -> jdbc.sql("""
                        INSERT INTO categories (id, parent_id, name, slug, path, id_path, top)
                        VALUES (?, 4, 'Same', 'same', CONCAT('Business › ', ?), CONCAT('/4/', ?, '/'), 'Business')
                        """)
                .params(id, id, id)
                .update());

        var byName = mvc.perform(get("/admin/parents").param("q", "Same").param("moving", "3"))
                .andExpect(content().string(containsString("Business › 100</option>")))
                .andExpect(content().string(not(containsString("value=\"229\""))))
                .andExpect(content().string(containsString("More match.")))
                .andReturn().getResponse().getContentAsString(UTF_8);

        assertThat(byName.indexOf("Business › 100")).isLessThan(byName.indexOf("Business › 101"));
        mvc.perform(get("/admin/parents").param("q", "229").param("moving", "3"))
                .andExpect(content().string(containsString("value=\"229\"")));
        mvc.perform(get("/admin/parents").param("q", "3").param("moving", "2"))
                .andExpect(content().string(not(containsString("<option"))));
    }

    private void subcategory(int id, String name, int links) {
        jdbc.sql("""
                        INSERT INTO categories (id, parent_id, name, slug, path, id_path, top, subtree_count)
                        VALUES (?, 4, ?, 's', CONCAT('Business › ', ?), CONCAT('/4/', ?, '/'), 'Business', ?)
                        """)
                .params(id, name, name, id, links)
                .update();
    }

    private static List<String> heldBack(String page) {
        return Pattern.compile("index__item--past40\">.*?index__name\">([^<]+)<", Pattern.DOTALL)
                .matcher(page)
                .results()
                .map(match -> match.group(1))
                .toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, SECONDS);
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    private void edit(long link, String change, String sentence) throws Exception {
        send("/admin/links/" + link, "{\"url\":\"https://11.example\",\"title\":\"Slide\"," + change + "}")
                .andExpect(jsonPath("$.sentence").value(sentence));
    }

    private void bulk(String action, String selection, String sentence) throws Exception {
        sendSelection(action, selection)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sentence").value(sentence));
    }

    private ResultActions sendSelection(String action, String selection) throws Exception {
        return send("/admin/links/" + action, "{\"links\":" + selection + "}");
    }

    private ResultActions send(String url, String json) throws Exception {
        return mvc.perform(post(url).contentType(APPLICATION_JSON).content(json));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackageClasses = CatalogAdmin.class)
    @ComponentScan(basePackageClasses = {CatalogAdmin.class, Format.class},
            excludeFilters = @ComponentScan.Filter(TestConfiguration.class))
    @Import({MySqlFixture.class, WebFakes.class})
    static class App {
    }
}
