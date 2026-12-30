package guru.junaid.directory.mysql;

import static guru.junaid.directory.mysql.MySqlFixture.seed;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(classes = MySqlTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
abstract class MySqlTest {

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void seedCatalog() {
        seed(jdbc);
    }

    long number(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }

    String text(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(String.class).single();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @ComponentScan(basePackageClasses = CatalogAdmin.class, useDefaultFilters = true,
            excludeFilters = @ComponentScan.Filter(org.springframework.boot.test.context.TestConfiguration.class))
    @Import(MySqlFixture.class)
    static class App {
    }
}
