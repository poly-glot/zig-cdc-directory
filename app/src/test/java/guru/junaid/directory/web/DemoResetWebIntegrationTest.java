package guru.junaid.directory.web;

import static guru.junaid.directory.mysql.MySqlFixture.MUSIC;
import static guru.junaid.directory.mysql.MySqlFixture.seed;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import guru.junaid.directory.mysql.DemoReset;
import guru.junaid.directory.mysql.Refusal;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(classes = WebIntegrationTest.App.class)
@AutoConfigureMockMvc
class DemoResetWebIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    DemoReset demo;

    @BeforeEach
    void seedCatalog() {
        seed(jdbc);
        when(demo.undoneAfter()).thenReturn(Optional.of(Duration.ofHours(1)));
    }

    @Test
    void theAdminSaysWhenChangesAreUndone() throws Exception {
        mvc.perform(get("/admin"))
                .andExpect(content().string(containsString("Changes are undone an hour after the first one.")));

        verify(demo).restoreIfDue(any(), any());
    }

    @Test
    void aSuccessfulChangeIsReportedAsOne() throws Exception {
        rename("Tunes").andExpect(status().isOk());

        verify(demo).endChange(true);
    }

    @Test
    void aRefusedChangeIsNot() throws Exception {
        rename("").andExpect(status().isBadRequest());

        verify(demo).endChange(false);
    }

    @Test
    void aChangeDuringARestoreIsAnsweredAtOnce() throws Exception {
        doThrow(new Refusal("The demo data is being reset.")).when(demo).beginChange();

        rename("Tunes")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The demo data is being reset."));
    }

    @Test
    void aRebuildIsNotAChangeToUndo() throws Exception {
        mvc.perform(post("/admin/rebuild").contentType(APPLICATION_JSON).content("{}")).andExpect(status().isOk());

        verify(demo).beginChange();
        verify(demo).endChange(false);
    }

    private ResultActions rename(String name) throws Exception {
        return mvc.perform(post("/admin/categories/{id}/rename", MUSIC)
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\"}"));
    }
}
