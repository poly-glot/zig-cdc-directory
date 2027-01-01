package guru.junaid.directory.web;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.AriaRole;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SiteBrowserIntegrationTest extends BrowserTest {

    @Test
    void theOtherStoreAnswersOnceItIsChosen() {
        open("/category/1");
        assertThat(answer()).hasText(Pattern.compile("^Elasticsearch answered in"));

        button("MySQL").click();

        assertThat(answer()).hasText(Pattern.compile("^MySQL answered in"));
        assertThat(button("MySQL")).hasAttribute("aria-pressed", "true");

        page.reload();
        assertThat(answer()).hasText(Pattern.compile("^MySQL answered in"));
    }

    @Test
    void anErrorPageStillSwitchesStores() {
        elasticsearch.disconnect();
        open("/category/1");
        assertThat(page.locator("h1")).hasText("Elasticsearch could not answer");
        assertThat(button("MySQL")).isVisible();

        button("MySQL").click();

        assertThat(answer()).hasText(Pattern.compile("^MySQL answered in"));
    }

    @Test
    void detailsOpensTheToolbarAndClosesItAgain() {
        proof.measure();
        open("/");
        assertThat(toolbar()).isHidden();

        button("Details").click();

        assertThat(toolbar()).isVisible();
        assertThat(toolbar()).isFocused();
        assertThat(button("Details")).hasAttribute("aria-expanded", "true");
        assertThat(figure("mysql")).hasText("2 links");

        button("Details").click();

        assertThat(toolbar()).isHidden();
        assertThat(button("Details")).hasAttribute("aria-expanded", "false");
    }

    @Test
    void escapeInTheToolbarClosesItAndReturnsFocus() {
        open("/");
        button("Details").click();

        page.keyboard().press("Escape");

        assertThat(toolbar()).isHidden();
        assertThat(button("Details")).isFocused();
    }

    @Test
    void escapeInTheSearchBoxOnlyClearsTheBox() {
        open("/");
        button("Details").click();

        var box = page.getByRole(AriaRole.SEARCHBOX);
        box.fill("slide");
        box.press("Escape");

        assertThat(box).hasValue("");
        assertThat(box).isFocused();
        assertThat(toolbar()).isVisible();
    }

    @Test
    void theSyncCheckIsAskedForOnlyWhenDetailsOpens() {
        proof.measure();
        var asked = sentTo("/proof");

        open("/");
        page.waitForLoadState(LoadState.NETWORKIDLE);

        assertThat(page.locator("[data-sync]")).hasText("Sync with MySQL: –");
        Assertions.assertThat(asked).isEmpty();

        button("Details").click();

        assertThat(page.locator("[data-sync]")).hasText("In sync with MySQL");
        Assertions.assertThat(asked).hasSize(1);
    }

    @ParameterizedTest
    @MethodSource("failures")
    void figuresThatCannotBeConfirmedAreDashes(Consumer<Route> failure) {
        proof.measure();
        open("/");
        button("Details").click();
        assertThat(page.locator("[data-sync]")).hasText("In sync with MySQL");
        button("Details").click();

        page.route("**/proof", failure);
        button("Details").click();

        assertThat(page.locator("[data-sync]")).hasText("Sync with MySQL: –");
        assertThat(page.locator("[data-connector]")).hasText("Connector –");
        assertThat(figure("mysql")).hasText("–");
        assertThat(figure("checksums")).hasText("Checksums –");
    }

    static Stream<Consumer<Route>> failures() {
        return Stream.of(Route::abort, route -> route.fulfill(BROKEN));
    }
}
