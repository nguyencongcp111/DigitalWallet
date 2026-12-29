package com.digitalwallet.payment.admin;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.digitalwallet.payment.admin.AdminViews.Group;
import com.digitalwallet.payment.admin.AdminViews.Label;
import com.digitalwallet.payment.common.GlobalExceptionHandler;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AdminCaseControllerTest {
    private final CaseService cases = mock(CaseService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AdminCaseController(cases))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private final UUID tx = UUID.randomUUID(), admin = UUID.randomUUID();

    @Test
    void labelsAsTheCaller() throws Exception {
        mvc.perform(post("/api/admin/cases/{id}/labels", tx).header("X-Account-Id", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"label\":\"FRAUD\",\"note\":\"n\"}")).andExpect(status().isOk());
        verify(cases).label(tx, admin, Label.FRAUD, "n", false);
    }

    @Test
    void listsByState() throws Exception {
        mvc.perform(get("/api/admin/cases")).andExpect(status().isOk());
        verify(cases).open(0);
        mvc.perform(get("/api/admin/cases?state=labelled&page=2&label=FRAUD&group=DISAGREE&rules=HIGH&model=LOW&version=rf:1"))
                .andExpect(status().isOk());
        verify(cases).labelled(2, Label.FRAUD, Group.DISAGREE, "HIGH", "LOW", "rf:1");
    }

    @Test
    void badInputIsAClientError() throws Exception {
        mvc.perform(post("/api/admin/cases/{id}/labels", tx).header("X-Account-Id", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"label\":\"MAYBE\"}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get("/api/admin/cases/not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/cases?state=labelled&label=MAYBE")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/cases?state=x")).andExpect(status().isBadRequest());
        verifyNoInteractions(cases);
    }

    @Test
    void csvIsADownload() throws Exception {
        when(cases.csv()).thenReturn("a,b\n");
        mvc.perform(get("/api/admin/labels.csv")).andExpect(status().isOk()).andExpect(content().string("a,b\n"))
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"labels.csv\""));
    }
}
