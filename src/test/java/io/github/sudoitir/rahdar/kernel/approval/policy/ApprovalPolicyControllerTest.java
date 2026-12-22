package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.version;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyController;
import io.github.sudoitir.rahdar.kernel.approval.web.GateProblemAdvice;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The shapes of the policies API: a page, a new policy, and a refusal that names each field. */
class ApprovalPolicyControllerTest {

    private static final String BODY = "{\"name\":\"Purges\",\"types\":[\"subscription.purge\"],\"ttlSeconds\":3600}";

    private final ApprovalPolicies policies = mock(ApprovalPolicies.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ApprovalPolicyController(policies))
            .setControllerAdvice(new GateProblemAdvice())
            .build();

    @Test
    void aListIsAPageWithItsCursor() throws Exception {
        PolicyVersion policy = version(draft("Purges", "subscription.purge"));
        when(policies.list(any(), eq(1)))
                .thenReturn(CursorPage.of(List.of(policy), 1, policy.policyId().toString()));

        mvc.perform(get("/approval-policies").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.next").value(policy.policyId().toString()))
                .andExpect(jsonPath("$.data[0].id").value(policy.policyId().toString()))
                .andExpect(jsonPath("$.data[0].name").value("Purges"));
    }

    @Test
    void whatIsLeftOutHasADefault() throws Exception {
        when(policies.create(draft("Purges", "subscription.purge")))
                .thenReturn(version(draft("Purges", "subscription.purge")));

        mvc.perform(post("/approval-policies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.mfaRequired").value(false));
    }

    @Test
    void anUnacceptablePolicyNamesEachField() throws Exception {
        when(policies.create(any()))
                .thenThrow(new PolicyInvalidException(List.of(new PolicyViolation("name", "Another policy has it."))));

        mvc.perform(post("/approval-policies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://rahdar.dev/problems/validation"))
                .andExpect(jsonPath("$.errors[0].field").value("name"));
    }

    @Test
    void aDeletionNamesTheVersionItIsAbout() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(delete("/approval-policies/{id}", id).param("baseVersion", "4"))
                .andExpect(status().isNoContent());

        verify(policies).delete(id, 4);
    }
}
