package guru.junaid.directory.web;

import static guru.junaid.directory.mysql.MySqlFixture.fillGuitar;
import static guru.junaid.directory.mysql.MySqlFixture.seed;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

@SpringBootTest(classes = WebIntegrationTest.App.class)
@AutoConfigureMockMvc
class ScriptNamesIntegrationTest {

    private static final Pattern ATTRIBUTE = Pattern.compile("\\bdata-([a-z-]+)");
    private static final Pattern READ_ATTRIBUTE = Pattern.compile("\\[data-([a-z-]+)|dataset\\.([a-zA-Z]+)");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FakeProof proof;

    @BeforeEach
    void reset() {
        seed(jdbc);
        proof.reset();
    }

    @ParameterizedTest
    @MethodSource("answers")
    void theScriptsFindEveryFieldTheyReadInAnAnswer(RequestBuilder request, List<String> read) throws Exception {
        Map<String, Object> answer = JsonPath.read(body(request), "$");

        assertThat(answer).containsKeys(read.toArray(String[]::new));
    }

    static Stream<Arguments> answers() {
        var approval = post("/admin/links/approve").contentType(APPLICATION_JSON).content("{\"links\": [13]}");

        return Stream.of(
                Arguments.of(get("/proof"),
                        List.of("behind", "binary", "checksums", "elasticsearch", "inSync", "memory", "mysql")),
                Arguments.of(get("/admin/rebuild"),
                        List.of("indexUsable", "progress", "proof", "rowsDone", "rowsTotal", "sentence", "state")),
                Arguments.of(approval, List.of("acknowledged", "acknowledgedPercent", "events", "proof", "read",
                        "searchable", "select", "sentence", "spread")));
    }

    @Test
    void aRefusalHasAMessage() throws Exception {
        var refused = post("/admin/links/999/delete").contentType(APPLICATION_JSON).content("{}");

        mvc.perform(refused).andExpect(status().isConflict()).andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void theDeskCarriesEverythingAnActionReadsFromIt() throws Exception {
        var desk = body(get("/admin/desk/3"));

        assertThat(attributesOf(desk, "<div class=\"headline[^>]*>"))
                .contains("category", "count", "listed", "name", "path", "pending", "total");
        assertThat(attributesOf(desk, "<tr data-[^>]*>"))
                .contains("description", "filed-in", "link", "path", "status", "title", "url");
    }

    @Test
    void everyAttributeTheScriptsNameIsOnAPage() throws Exception {
        fillGuitar(jdbc);

        var pages = body(get("/")) + body(get("/admin").param("category", "1")) + body(get("/admin/desk/3"));
        var present = ATTRIBUTE.matcher(pages).results().map(found -> found.group(1)).toList();

        for (var script : scripts()) {
            var read = READ_ATTRIBUTE.matcher(script.getContentAsString(UTF_8)).results()
                    .map(found -> found.group(1) == null ? dashed(found.group(2)) : found.group(1))
                    .toList();

            assertThat(present).as(script.getFilename()).containsAll(read);
        }
    }

    @Test
    void everyModuleIsImportedUnderItsContentHash() throws Exception {
        var page = body(get("/")).replace("\\/", "/");

        for (var script : scripts()) {
            var name = script.getFilename().replace(".js", "");

            assertThat(page).containsPattern("\"/js/" + name + "\\.js\":\"/js/" + name + "-[0-9a-f]{32}\\.js\"");
        }
    }

    private String body(RequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(UTF_8);
    }

    private static List<String> attributesOf(String html, String tag) {
        var found = Pattern.compile(tag).matcher(html);
        assertThat(found.find()).isTrue();

        return ATTRIBUTE.matcher(found.group()).results().map(match -> match.group(1)).toList();
    }

    private static String dashed(String property) {
        return property.replaceAll("([A-Z])", "-$1").toLowerCase(Locale.ROOT);
    }

    private static Resource[] scripts() throws IOException {
        return new PathMatchingResourcePatternResolver().getResources("classpath:/static/js/*.js");
    }
}
