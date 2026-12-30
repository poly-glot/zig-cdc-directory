package guru.junaid.directory.search;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.TextEmbedder;
import guru.junaid.directory.mysql.CatalogAdmin;
import guru.junaid.directory.mysql.MySqlFixture;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = StoresAgreeIntegrationTest.App.class, webEnvironment = WebEnvironment.NONE)
@TestInstance(Lifecycle.PER_CLASS)
class StoresAgreeIntegrationTest {

    private static final SeededElasticsearch SERVER = new SeededElasticsearch();

    @Autowired
    private Directory mysql;

    @Autowired
    private Directory elasticsearch;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TextEmbedder embedder;

    @DynamicPropertySource
    static void connectAsReader(DynamicPropertyRegistry registry) {
        SERVER.start();

        registry.add("spring.elasticsearch.password", () -> SeededElasticsearch.PASSWORD);
        registry.add("spring.elasticsearch.uris", SERVER::url);
        registry.add("spring.elasticsearch.username", () -> SeededElasticsearch.READER);
    }

    @BeforeAll
    void seed() throws Exception {
        SERVER.seed(embedder);

        for (var row : SeededElasticsearch.rows("categories.tsv")) {
            jdbc.sql("""
                            INSERT INTO categories (id, parent_id, name, slug, path, id_path, top, link_count, subtree_count)
                            VALUES (?, NULLIF(?, ''), ?, ?, ?, ?, ?, ?, ?)""")
                    .params(Arrays.asList((Object[]) row))
                    .update();
        }

        for (var row : SeededElasticsearch.rows("links.tsv")) {
            jdbc.sql("INSERT INTO links (id, category_id, url, title, description, status) VALUES (?, ?, ?, ?, ?, 'approved')")
                    .params(Arrays.asList((Object[]) row).subList(0, 5))
                    .update();
        }
    }

    @AfterAll
    void stop() {
        SERVER.close();
    }

    @Test
    void everyPageOfEveryCategoryIsTheSameOnBothStores() throws Exception {
        for (var row : SeededElasticsearch.rows("categories.tsv")) {
            var id = Long.parseLong(row[0]);
            var pages = mysql.category(id, 1).orElseThrow().pages();

            for (var page = 1; page <= pages + 1; page++) {
                assertThat(elasticsearch.category(id, page)).as("%s, page %d", row[4], page).isEqualTo(mysql.category(id, page));
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackageClasses = CatalogAdmin.class)
    @ComponentScan(basePackageClasses = CatalogAdmin.class,
            excludeFilters = @ComponentScan.Filter(org.springframework.boot.test.context.TestConfiguration.class))
    @Import({ElasticsearchDirectory.class, MySqlFixture.class})
    static class App {
    }
}
