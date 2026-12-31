package guru.junaid.directory.web;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Playwright;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

final class Chromium {

    private static final String IMAGE = "chromedp/headless-shell:160.0.8195.45";
    private static final int DEVTOOLS = 9222;

    private static Browser browser;

    private Chromium() {
    }

    static synchronized Browser reaching(int port) {
        Testcontainers.exposeHostPorts(port);

        if (browser == null) {
            browser = start();
        }

        return browser;
    }

    static String address(int port) {
        return "http://" + GenericContainer.INTERNAL_HOST_HOSTNAME + ":" + port;
    }

    @SuppressWarnings("resource")
    private static Browser start() {
        var container = new GenericContainer<>(IMAGE)
                .withAccessToHost(true)
                .withExposedPorts(DEVTOOLS)
                .withSharedMemorySize(512L * 1024 * 1024)
                .waitingFor(Wait.forLogMessage(".*DevTools listening on.*", 1));
        container.start();

        var options = new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"));
        var devTools = "http://" + numeric(container.getHost()) + ":" + container.getMappedPort(DEVTOOLS);

        return Playwright.create(options).chromium().connectOverCDP(devTools);
    }

    private static String numeric(String host) {
        try {
            return InetAddress.getByName(host).getHostAddress();
        } catch (UnknownHostException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
