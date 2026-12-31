package guru.junaid.directory.web;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;
import java.util.ArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RebuildBrowserIntegrationTest extends BrowserTest {

    private static final String STATUS = "**/admin/rebuild";
    private static final int POLL_MS = 1000;

    @BeforeEach
    void holdTheClock() {
        page.clock().install();
    }

    @Test
    void aRebuildIsConfirmedFollowedAndReportedOnce() {
        proof.measure();
        open("/admin?category=3");
        button("Rebuild search index").click();
        assertThat(page.getByRole(AriaRole.DIALOG)).containsText("Rebuild the search index from MySQL?");
        assertThat(proof.rebuild().indexUsable()).isTrue();

        button("Rebuild").click();

        assertThat(answer()).hasText("Rebuilding the search index from MySQL");
        assertThat(progress()).isVisible();
        assertThat(progress()).not().hasAttribute("value", "1");
        assertThat(toolbar().locator(".proof")).isHidden();

        proof.advance(40, 100);
        tick();
        assertThat(count()).hasText("40 of 100 links · 50 a second");
        assertThat(progress()).hasAttribute("value", "40");
        assertThat(progress()).hasAttribute("max", "100");

        proof.finish();
        tick();
        assertThat(answer()).hasText("2 links rebuilt in 5 min 23 s.");
        assertThat(progress()).isHidden();
        assertThat(figure("mysql")).isVisible();
        assertThat(figure("mysql")).hasText("2 links");

        var polls = sentTo("/admin/rebuild");
        page.clock().runFor(5 * POLL_MS);
        assertThat(polls).isEmpty();
    }

    @Test
    void aRunningRebuildIsPickedUpWhenTheAdminOpens() {
        proof.advance(40, 100);

        open("/admin?category=3");

        assertThat(toolbar()).isVisible();
        assertThat(count()).hasText("40 of 100 links · 50 a second");

        button("Close").click();
        button("Details").click();

        assertThat(progress()).isVisible();
        assertThat(toolbar().locator(".proof")).isHidden();
    }

    @Test
    void oneFailedPollDoesNotEndTheProgress() {
        proof.advance(40, 100);
        open("/admin?category=3");
        assertThat(count()).hasText("40 of 100 links · 50 a second");

        var failed = new ArrayList<Request>();
        page.onRequestFailed(failed::add);
        page.route(STATUS, Route::abort);
        tick();
        page.waitForCondition(() -> !failed.isEmpty());
        page.unroute(STATUS);
        proof.advance(60, 100);
        tick();

        assertThat(count()).hasText("60 of 100 links · 50 a second");
    }

    @Test
    void aSaveDuringARebuildKeepsTheProgressAndItsOwnOutcome() {
        proof.advance(40, 100);
        open("/admin?category=3");
        save();
        assertThat(answer()).hasText("1 link updated in 0.09 s.");

        proof.advance(60, 100);
        tick();

        assertThat(count()).hasText("60 of 100 links · 50 a second");
        assertThat(progress()).isVisible();
        assertThat(answer()).hasText("1 link updated in 0.09 s.");

        proof.finish();
        tick();

        assertThat(count()).hasText("2 links rebuilt in 5 min 23 s.");
        assertThat(progress()).isHidden();
        assertThat(answer()).hasText("1 link updated in 0.09 s.");
    }

    @Test
    void aSaveLeavesTheProgressOnScreenWhileNoPollIsAnswered() {
        var held = new ArrayList<Route>();
        proof.advance(40, 100);
        open("/admin?category=3");
        page.route(STATUS, held::add);
        page.waitForRequest(STATUS, this::tick);

        save();
        assertThat(answer()).hasText("1 link updated in 0.09 s.");
        assertThat(progress()).isVisible();

        page.route("**/admin/links/11", route -> route.fulfill(BROKEN));
        save();
        assertThat(answer()).hasText("The server answered 500.");
        assertThat(progress()).isVisible();
        assertThat(count()).hasText("40 of 100 links · 50 a second");

        proof.advance(60, 100);
        held.getFirst().resume();
        assertThat(count()).hasText("60 of 100 links · 50 a second");
    }

    @Test
    void aLatePollDoesNotReplaceSaving() {
        var saves = new ArrayList<Route>();
        var polls = new ArrayList<Route>();
        proof.advance(40, 100);
        open("/admin?category=3");
        page.route(STATUS, polls::add);
        page.route("**/admin/links/11", saves::add);
        page.waitForRequest(STATUS, this::tick);
        save();
        assertThat(answer()).hasText("Saving");

        proof.advance(60, 100);
        polls.getFirst().resume();

        assertThat(count()).hasText("60 of 100 links · 50 a second");
        assertThat(answer()).hasText("Saving");

        saves.getFirst().resume();
        assertThat(answer()).hasText("1 link updated in 0.09 s.");
    }

    @Test
    void aListThatCannotBeReadIsStillReportedAfterTheNextPoll() {
        proof.advance(40, 100);
        open("/admin?category=3");
        page.route("**/admin/desk/**", route -> route.fulfill(BROKEN));
        page.locator(".tree").getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Business")).click();
        assertThat(answer()).containsText("The list could not be read. The server answered 500.");

        proof.advance(60, 100);
        tick();

        assertThat(count()).hasText("60 of 100 links · 50 a second");
        assertThat(answer()).containsText("The list could not be read. The server answered 500.");
    }

    @Test
    void aPollThatChangesNothingDoesNotWriteTheAnnouncementAgain() {
        proof.advance(40, 100);
        open("/admin?category=3");
        assertThat(answer()).hasText("Rebuilding the search index from MySQL");
        page.evaluate("""
                () => {
                    window.writes = 0;
                    const count = () => { window.writes += 1; };
                    for (const live of document.querySelectorAll('.strip__answer, .toolbar__sentence')) {
                        new MutationObserver(count).observe(live, { characterData: true, childList: true, subtree: true });
                    }
                }
                """);

        proof.advance(60, 100);
        tick();

        assertThat(count()).hasText("60 of 100 links · 50 a second");
        assertThat(page.evaluate("() => window.writes")).isEqualTo(0);
    }

    private void save() {
        button("Edit Slide Guitar Primer").click();
        button("Save to MySQL").click();
    }

    private void tick() {
        page.clock().runFor(POLL_MS);
    }

    private Locator progress() {
        return page.getByRole(AriaRole.PROGRESSBAR);
    }

    private Locator count() {
        return page.locator(".toolbar__count");
    }
}
