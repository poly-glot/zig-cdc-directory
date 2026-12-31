package guru.junaid.directory.web;

import static guru.junaid.directory.mysql.MySqlFixture.seed;
import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(classes = WebIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class BrowserTest {

    static final Route.FulfillOptions BROKEN = new Route.FulfillOptions()
            .setStatus(500).setContentType("text/html").setBody("<h1>Whitelabel</h1>");

    @LocalServerPort
    int port;

    @Autowired
    FakeElasticsearch elasticsearch;

    @Autowired
    FakeProof proof;

    @Autowired
    JdbcClient jdbc;

    Page page;

    private final List<String> uncaught = new CopyOnWriteArrayList<>();
    private BrowserContext context;

    @BeforeEach
    void openBrowser() {
        seed(jdbc);
        elasticsearch.reset();
        proof.reset();

        context = Chromium.reaching(port).newContext();
        page = context.newPage();
        page.onPageError(uncaught::add);
    }

    @AfterEach
    void nothingWasLeftUncaught() {
        context.close();

        assertThat(uncaught).isEmpty();
    }

    void open(String path) {
        page.navigate(Chromium.address(port) + path);
    }

    List<Request> sentTo(String path) {
        var sent = new CopyOnWriteArrayList<Request>();
        page.onRequest(request -> {
            if (request.url().endsWith(path)) {
                sent.add(request);
            }
        });

        return sent;
    }

    Locator button(String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    Locator toolbar() {
        return page.locator(".toolbar");
    }

    Locator answer() {
        return page.locator(".strip__answer");
    }

    Locator figure(String name) {
        return page.locator("[data-proof=" + name + "]");
    }
}
