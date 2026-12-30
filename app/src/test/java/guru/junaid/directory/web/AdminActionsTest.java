package guru.junaid.directory.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.mysql.CatalogAdmin;
import guru.junaid.directory.mysql.CategoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

class AdminActionsTest {

    @Test
    void aChangeThatCannotGetItsLocksIsAPlainMessage() throws Exception {
        var admin = mock(CatalogAdmin.class);
        when(admin.approvePending(3)).thenThrow(new CannotAcquireLockException("Lock wait timeout exceeded"));

        standaloneSetup(new AdminActions(admin, mock(CategoryRepository.class), mock(Proof.class))).build()
                .perform(post("/admin/categories/3/approve").contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Someone else changed this at the same time. Try again."));
    }
}
