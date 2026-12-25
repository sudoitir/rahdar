package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.draft;
import static io.github.sudoitir.rahdar.kernel.approval.policy.Policies.version;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyController;
import io.github.sudoitir.rahdar.kernel.approval.web.GateProblemAdvice;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The shapes of the policies API: a page, a new policy, and a refusal that names each field. */
class ApprovalPolicyControllerTest {

    private static final String BODY = "{\"name\":\"Purges\",\"types\":[\"subscription.purge\"],\"ttlSeconds\":3600}";

    private final ApprovalPolicies policies = mock(ApprovalPolicies.class);
    private final PolicyFiles files = mock(PolicyFiles.class);
    private final PolicyActivity activity = mock(PolicyActivity.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ApprovalPolicyController(policies, files, activity))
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
    void aPolicyIsTriedBeforeItIsComplete() throws Exception {
        PolicyDraft unnamed = new PolicyDraft("", List.of("a"), List.of(), List.of(), List.of(), 5, 0, 0, false);
        when(activity.tried(List.of(unnamed)))
                .thenReturn(new PolicyActivity.Trials(
                        Instant.EPOCH,
                        true,
                        7,
                        List.of(new PolicyActivity.Tried(
                                2, 3, 4, List.of(new PolicyActivity.Day(Instant.EPOCH, 7, 2)), List.of()))));

        mvc.perform(post("/approval-policies/trial")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"policies\":[{\"types\":[\"a\"],\"minCount\":5}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.limited").value(true))
                .andExpect(jsonPath("$.changes").value(7))
                .andExpect(jsonPath("$.policies[0].held").value(2))
                .andExpect(jsonPath("$.policies[0].untold").value(3))
                .andExpect(jsonPath("$.policies[0].alwaysHeld").value(4))
                .andExpect(jsonPath("$.policies[0].days[0].changes").value(7));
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
    void anExportReadsBackAsAnImport() throws Exception {
        PolicyVersion policy = version(draft("Purges", "subscription.purge"));
        NoticeRoute route = new NoticeRoute(
                UUID.randomUUID(), List.of(HeldEvent.Kind.REQUESTED), false, List.of(), List.of(UUID.randomUUID()));
        when(files.export()).thenReturn(ApprovalPolicyFile.of(List.of(policy), List.of(route), Instant.EPOCH));
        when(files.importPolicies(any(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(new PolicyFiles.Imported(
                        true,
                        true,
                        List.of(),
                        List.of(),
                        List.of(new RouteResult(route.channelId(), "on-call", RouteOutcome.NEW, null))));
        String exported = mvc.perform(get("/approval-policies/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.format").value("approval-policies"))
                .andExpect(jsonPath("$.formatVersion").value(1))
                .andExpect(jsonPath("$.policies[0].versions[0].policy.name").value("Purges"))
                .andExpect(jsonPath("$.managePermission").doesNotHaveJsonPath())
                .andReturn()
                .getResponse()
                .getContentAsString();

        mvc.perform(post("/approval-policies/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"file\":" + exported + ",\"operationTypes\":{\"a:b\":\"c\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.staged").value(true))
                .andExpect(jsonPath("$.notificationRoutes[0].channel").value("on-call"))
                .andExpect(jsonPath("$.notificationRoutes[0].outcome").value("NEW"));

        verify(files)
                .importPolicies(
                        assertArg(file -> {
                            assertThat(PolicyTransfer.read(file.read(), Map.of(), Policies.validator(), Instant.now())
                                            .getFirst()
                                            .versions())
                                    .containsExactly(policy);
                            assertThat(file.readRoutes()).containsExactly(route);
                        }),
                        eq(Map.of("a:b", "c")),
                        isNull(),
                        eq(false),
                        eq(false));
    }

    @Test
    void aFileOfAnotherFormatIsRefused() {
        assertThatThrownBy(() -> new ApprovalPolicyFile("approval-policies", 2, null, List.of(), null, null).read())
                .hasMessageContaining("formatVersion 1");
        assertThatThrownBy(() -> new ApprovalPolicyFile("something", 1, null, List.of(), null, null).read())
                .hasMessageContaining("not a file of approval policies");
    }

    @Test
    void aDeletionNamesTheVersionItIsAbout() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(delete("/approval-policies/{id}", id).param("baseVersion", "4"))
                .andExpect(status().isNoContent());

        verify(policies).delete(id, 4);
    }
}
