package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class HttpClientsTest {

    @Test
    @Timeout(10)
    void aServerThatNeverAnswersIsGivenUpOn() throws IOException {
        try (var silent = new ServerSocket(0)) {
            var client = HttpClients.to("http://127.0.0.1:" + silent.getLocalPort(), Duration.ofMillis(100));

            assertThatThrownBy(() -> client.get().uri("/").retrieve().toBodilessEntity())
                    .hasRootCauseInstanceOf(HttpTimeoutException.class);
        }
    }
}
