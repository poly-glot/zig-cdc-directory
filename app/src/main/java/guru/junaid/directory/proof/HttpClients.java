package guru.junaid.directory.proof;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

final class HttpClients {

    static final Duration READ_LIMIT = Duration.ofSeconds(30);

    private static final Duration CONNECT_LIMIT = Duration.ofSeconds(2);

    private HttpClients() {}

    static RestClient to(String url, Duration readLimit) {
        return builder(url, CONNECT_LIMIT, readLimit).build();
    }

    static RestClient.Builder builder(String url, Duration connectLimit, Duration readLimit) {
        return builder(url, connectLimit, readLimit, SslBundle.systemDefault());
    }

    static RestClient.Builder builder(String url, Duration connectLimit, Duration readLimit, SslBundle trusted) {
        var client = HttpClient.newBuilder()
                .connectTimeout(connectLimit)
                .sslContext(trusted.createSslContext())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        var requests = new JdkClientHttpRequestFactory(client);
        requests.setReadTimeout(readLimit);

        return RestClient.builder().baseUrl(url).requestFactory(requests);
    }
}
