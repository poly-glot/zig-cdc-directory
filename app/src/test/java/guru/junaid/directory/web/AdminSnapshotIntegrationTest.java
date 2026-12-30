package guru.junaid.directory.web;

import static guru.junaid.directory.mysql.MySqlFixture.GUITAR;
import static guru.junaid.directory.mysql.MySqlFixture.seed;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import guru.junaid.directory.mysql.LinkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes = WebIntegrationTest.App.class)
@AutoConfigureMockMvc
class AdminSnapshotIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    LinkRepository links;

    @BeforeEach
    void seedCatalog() {
        seed(jdbc);
    }

    @Test
    void aCategoryDeletedWhileItsLinksAreLookedUpStillHasItsPath() throws Exception {
        doAnswer(thenDeleteMusic()).when(links).findByTitle(anyString(), anyString());

        mvc.perform(get("/admin/find/links").param("q", "slide gui"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-path=\"Arts › Music › Guitar\"")));
    }

    @Test
    void aCategoryDeletedWhileItsDeskIsReadStillHasItsTrail() throws Exception {
        doAnswer(thenDeleteMusic()).when(links).countByCategoryIdAndStatus(anyLong(), any());

        mvc.perform(get("/admin/desk/{id}", GUITAR))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/admin?category=2\">Music</a>")));
    }

    private Answer<Object> thenDeleteMusic() {
        var stored = mockingDetails(links).getMockCreationSettings().getDefaultAnswer();

        return invocation -> {
            var found = stored.answer(invocation);
            Thread.ofVirtual().start(() -> jdbc.sql("DELETE FROM categories WHERE id IN (2, 3) ORDER BY id DESC").update()).join();

            return found;
        };
    }
}
