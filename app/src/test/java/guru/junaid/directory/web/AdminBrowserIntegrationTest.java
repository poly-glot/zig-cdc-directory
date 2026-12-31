package guru.junaid.directory.web;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.assertions.LocatorAssertions.IsCheckedOptions;
import com.microsoft.playwright.options.AriaRole;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;

class AdminBrowserIntegrationTest extends BrowserTest {

    private static final String GUITAR = "/admin?category=3";

    @Test
    void anEditSendsTheTextAndWhereTheLinkWasButNoUnchangedStatus() throws JSONException {
        open(GUITAR);
        button("Edit Slide Guitar Primer").click();
        page.getByLabel("Title").fill("Slide Guitar Basics");

        var sent = page.waitForRequest("**/admin/links/11", button("Save to MySQL")::click);

        JSONAssert.assertEquals("""
                {"title": "Slide Guitar Basics", "url": "https://11.example/", "description": "Lessons for beginners.", "openedIn": "3"}
                """, sent.postData(), true);
        assertThat(answer()).hasText("1 link updated in 0.09 s.");
        assertThat(row(11)).containsText("Slide Guitar Basics");
    }

    @Test
    void anEditSendsAStatusThatWasChanged() throws JSONException {
        open(GUITAR);
        button("Edit Slide Guitar Primer").click();
        page.getByLabel("Status").selectOption("REJECTED");

        var sent = page.waitForRequest("**/admin/links/11", button("Save to MySQL")::click);

        JSONAssert.assertEquals("{\"status\": \"REJECTED\"}", sent.postData(), false);
        assertThat(row(11)).containsText("Rejected");
    }

    @Test
    void selectedLinksAreApprovedTogether() throws JSONException {
        open(GUITAR);
        var whole = page.getByLabel("Select every link on this page");

        tick(13).check();

        assertThat(page.getByText("1 selected")).isVisible();
        assertThat(whole).isChecked(new IsCheckedOptions().setIndeterminate(true));

        whole.check();
        assertThat(page.getByText("5 selected")).isVisible();

        button("Clear").click();
        assertThat(button("Approve")).isHidden();

        tick(13).check();
        tick(14).check();
        var sent = page.waitForRequest("**/admin/links/approve", button("Approve")::click);

        JSONAssert.assertEquals("{\"links\": [\"13\", \"14\"]}", sent.postData(), true);
        assertThat(page.locator(".toolbar__sentence")).hasText("2 links added to search in 0.09 s.");
        assertThat(page.locator("[data-stage]")).hasText(new String[] {"1 ms", "61 ms", "90 ms"});
        assertThat(page.locator(".proof__event")).hasText(new String[] {"event line"});
        assertThat(figure("memory")).isVisible();
        assertThat(row(13)).containsText("Approved");
        assertThat(row(14)).containsText("Approved");
    }

    @Test
    void anEditOfALinkSomeoneElseMovedIsRefusedAndTheListIsReadAgain() {
        open(GUITAR);
        button("Edit Slide Guitar Primer").click();
        jdbc.sql("UPDATE links SET category_id = 4 WHERE id = 11").update();

        button("Save to MySQL").click();

        assertThat(answer()).hasText("Someone else has just moved this link. Open it again.");
        assertThat(row(11)).hasCount(0);
        assertThat(row(12)).isVisible();
    }

    @ParameterizedTest
    @MethodSource("failures")
    void aFailedSaveKeepsTheDeskAndSaysWhatHappened(Consumer<Route> failure, String message) {
        proof.measure();
        open(GUITAR);
        page.route("**/admin/links/11", failure);
        button("Edit Slide Guitar Primer").click();

        button("Save to MySQL").click();

        assertThat(page.locator(".toolbar__sentence")).hasText(message);
        assertThat(figure("mysql")).isVisible();
        assertThat(figure("mysql")).hasText("2 links");
        assertThat(rows()).hasCount(5);

        button("Close").click();
        assertThat(button("Edit Slide Guitar Primer")).isFocused();
    }

    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of((Consumer<Route>) route -> route.fulfill(BROKEN), "The server answered 500."),
                Arguments.of((Consumer<Route>) Route::abort, "The server did not answer."));
    }

    @Test
    void focusGoesToDetailsWhenTheOpenerIsNoLongerShown() {
        open(GUITAR);
        page.route("**/admin/links/approve", route -> route.fulfill(BROKEN));
        tick(13).check();
        button("Approve").click();
        assertThat(answer()).hasText("The server answered 500.");
        button("Clear").click();

        button("Close").click();

        assertThat(button("Details")).isFocused();
    }

    @Test
    void aListThatCannotBeReadLeavesTheOneOnScreen() {
        open(GUITAR);
        page.route("**/admin/desk/**", route -> route.fulfill(BROKEN));

        treeLink("Business").click();

        assertThat(answer()).hasText("The list could not be read. The server answered 500.");
        assertThat(rows()).hasCount(5);
        assertThat(treeLink("Guitar")).hasAttribute("aria-current", "true");

        page.unroute("**/admin/desk/**");
        treeLink("Business").click();

        assertThat(heading()).hasText("Business");
        assertThat(answer()).hasText("Nothing changed yet");
    }

    @Test
    void aBranchThatCannotBeReadStaysClosed() {
        open("/admin?category=4");
        page.route("**/admin/tree/**", route -> route.fulfill(BROKEN));

        treeLink("Arts").click();

        assertThat(answer()).hasText("The categories could not be read. The server answered 500.");
        assertThat(treeLink("Arts")).hasAttribute("aria-expanded", "false");
    }

    @Test
    void aSavedChangeIsStillReportedWhenTheListCannotBeReadAgain() {
        open(GUITAR);
        page.route("**/admin/desk/**", route -> route.fulfill(BROKEN));
        button("Edit Slide Guitar Primer").click();

        button("Save to MySQL").click();

        assertThat(answer()).hasText(Pattern.compile("^1 link updated in 0\\.09 s\\. The list could not be read"));
        assertThat(rows()).hasCount(5);
    }

    @Test
    void aDoubleClickOnApproveSendsOneRequest() {
        var held = new ArrayList<Route>();
        var sent = sentTo("/admin/links/approve");
        open(GUITAR);
        page.route("**/admin/links/approve", held::add);
        tick(13).check();

        page.waitForRequest("**/admin/links/approve", button("Approve")::dblclick);
        assertThat(answer()).hasText("Saving");
        held.getFirst().resume();

        assertThat(answer()).hasText("1 link added to search in 0.09 s.");
        assertThat(sent).hasSize(1);
    }

    @Test
    void theTabsAreMovedThroughWithTheKeyboard() {
        open(GUITAR);
        var links = page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName(Pattern.compile("^Links")));
        var category = page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName(Pattern.compile("^Category")));

        links.press("ArrowRight");
        shows(category, "#panel-category", "#panel-links");
        category.press("ArrowRight");
        shows(links, "#panel-links", "#panel-category");
        links.press("ArrowLeft");
        shows(category, "#panel-category", "#panel-links");
        category.press("Home");
        shows(links, "#panel-links", "#panel-category");
        links.press("End");
        shows(category, "#panel-category", "#panel-links");

        page.reload();
        assertThat(category).hasAttribute("aria-selected", "true");
        assertThat(page.locator("#panel-category")).isVisible();
    }

    @Test
    void searchingShowsMatchesAndClearingReturnsToTheCategory() {
        open(GUITAR);
        var box = page.getByLabel("Find a category or link");

        box.fill("slide");

        assertThat(rows()).hasCount(3);
        assertThat(heading()).hasCount(0);

        box.fill("Bus");
        assertThat(page.locator(".tree__link")).hasText(new String[] {"Business"});

        box.fill("");

        assertThat(heading()).hasText("Guitar");
        assertThat(rows()).hasCount(5);
        assertThat(treeLink("Guitar")).hasAttribute("aria-current", "true");
    }

    @Test
    void anotherParentIsLookedUpInTheDialog() throws JSONException {
        open("/admin?category=3#category");
        button("Move").click();
        page.getByLabel("New parent").fill("Bus");
        assertThat(page.getByLabel("Matching categories").locator("option")).hasText(new String[] {"Business"});

        var sent = page.waitForRequest("**/admin/categories/3/move", button("Save to MySQL")::click);

        JSONAssert.assertEquals("{\"parentId\": \"4\"}", sent.postData(), false);
        assertThat(heading()).hasText("Guitar");
        assertThat(page.locator(".trail")).containsText("Business");
    }

    @Test
    void aFailedLookupIsReportedInTheDialog() {
        open("/admin?category=3#category");
        page.route("**/admin/parents**", route -> route.fulfill(BROKEN));
        button("Move").click();
        var dialog = page.getByRole(AriaRole.DIALOG);

        page.getByLabel("New parent").fill("Bus");

        assertThat(dialog.getByRole(AriaRole.STATUS)).hasText("The categories could not be read. The server answered 500.");

        page.unroute("**/admin/parents**");
        page.getByLabel("New parent").fill("Busi");

        assertThat(page.getByLabel("Matching categories").locator("option")).hasText(new String[] {"Business"});
        assertThat(dialog.getByRole(AriaRole.STATUS)).isHidden();
    }

    private void shows(Locator tab, String shown, String hidden) {
        assertThat(tab).hasAttribute("aria-selected", "true");
        assertThat(page.locator("[role=tab][aria-selected=true]")).hasCount(1);
        assertThat(page.locator(shown)).isVisible();
        assertThat(page.locator(hidden)).isHidden();
        assertThat(tab).isFocused();
    }

    private Locator heading() {
        return page.locator(".desk h1");
    }

    private Locator treeLink(String name) {
        return page.locator(".tree").getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(name).setExact(true));
    }

    private Locator rows() {
        return page.locator(".desk tbody tr");
    }

    private Locator row(long link) {
        return page.locator("[data-link='" + link + "']");
    }

    private Locator tick(long link) {
        return row(link).getByRole(AriaRole.CHECKBOX);
    }
}
