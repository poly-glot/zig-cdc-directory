package guru.junaid.directory.proof;

import co.elastic.clients.transport.rest5_client.low_level.Rest5ClientBuilder;
import java.util.Optional;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.message.BasicHeader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.elasticsearch.autoconfigure.Rest5ClientBuilderCustomizer;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

@Component
class SearchKey implements Rest5ClientBuilderCustomizer {

    private final Optional<String> authorization;

    SearchKey(@Value("${ELASTICSEARCH_API_KEY:}") String apiKey) {
        this.authorization = Optional.of(apiKey.strip())
                .filter(key -> !key.isEmpty())
                .map(key -> "ApiKey " + key);
    }

    Optional<String> authorization() {
        return authorization;
    }

    @Override
    public void customize(Rest5ClientBuilder builder) {
        authorization.ifPresent(value -> {
            var header = new BasicHeader(HttpHeaders.AUTHORIZATION, value);
            builder.setDefaultHeaders(new Header[] {header});
        });
    }
}
