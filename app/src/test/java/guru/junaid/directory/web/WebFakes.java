package guru.junaid.directory.web;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
class WebFakes {

    @Bean
    FakeProof proof() {
        return new FakeProof();
    }

    @Bean("elasticsearch")
    FakeElasticsearch elasticsearch() {
        return new FakeElasticsearch();
    }
}
