package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestService;
import io.github.sudoitir.rahdar.kernel.approval.GateTestKit.TestState;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** An operation previewed and run by its type: the same authority, the same record, and only what was previewed. */
@Import(GateTestKit.class)
class OperationTypesIntegrationTest extends PostgresIntegrationTest {

    private static final String PURGE = "test.purge";
    private static final Map<String, Object> ORDERS = Map.of("queue", "orders");

    @Autowired
    OperationTypes types;

    @Autowired
    GatedOperationRegistry operations;

    @Autowired
    TestService service;

    @Autowired
    TestState state;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void start() {
        jdbc.update("UPDATE plugin_install SET approval_provider = false");
        service.purged.clear();
        service.duringPurge = () -> {};
        state.etag = "state-1";
        signIn(GateTestKit.SERVICE_PERMISSION);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(String permission) {
        Set<Grant> grants = Set.of(new Grant(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, Set.of(permission)));
        RahdarPrincipal alice = new RahdarPrincipal(UUID.randomUUID(), "alice", grants, false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(alice, null, alice.getAuthorities()));
    }

    @Test
    void everyPublishedTypeSaysWhatItTakesAndNoneReturnsASecret() {
        List<OperationTypes.Published> all = types.list();

        assertThat(all)
                .extracting(OperationTypes.Published::type)
                .contains(PURGE, "kafka.topic.delete", "subscription.seek", "subscription.purge", "message.move");
        assertThat(all).allSatisfy(type -> {
            assertThat(type.description()).isNotBlank();
            assertThat(type.input()).containsEntry("additionalProperties", false);
            assertThat(operations.forType(type.type()).orElseThrow().mode()).isEqualTo(ExecutionMode.ON_APPROVAL);
        });
    }

    /** The console says what a policy holds from its own list of actions, so a type it does not know would be missing. */
    @Test
    void theConsoleKnowsEveryTypeThatAPolicyCanHold() throws IOException {
        String known = Files.readString(Path.of("web/src/features/approvals/actions.ts"));

        assertThat(operations.all())
                .extracting(GatedOperation::type)
                .filteredOn(type -> !type.startsWith("test.") && !EmergencyBrakes.TYPES.contains(type))
                .hasSizeGreaterThan(100)
                .allSatisfy(type -> assertThat(known).contains("'" + type + "': '"));
    }

    @Test
    void aPreviewSaysWhatItWouldDoAndDoesNothing() {
        OperationTypes.Plan plan = types.preview(PURGE, ORDERS);

        assertThat(plan.effect().count()).isEqualTo(state.count);
        assertThat(plan.decision().outcome()).isEqualTo(GatePreview.Outcome.RUN);
        assertThat(plan.etag()).isNotBlank();
        assertThat(service.purged).isEmpty();
    }

    @Test
    void runningWhatWasPreviewedAnswersWithItsRecord() {
        Operations.Detail done =
                types.run(PURGE, ORDERS, types.preview(PURGE, ORDERS).etag());

        assertThat(service.purged).containsExactly("orders");
        assertThat(done.operation().type()).isEqualTo(PURGE);
        assertThat(done.operation().state()).isEqualTo(OperationState.SUCCEEDED);
        assertThat(done.mine()).isTrue();
    }

    @Test
    void nothingRunsWhenTheStateMovedOrTheInputIsNotTheOnePreviewed() {
        String etag = types.preview(PURGE, ORDERS).etag();

        assertThatThrownBy(() -> types.run(PURGE, Map.of("queue", "payments"), etag))
                .isInstanceOf(StalePreviewException.class);
        state.etag = "state-2";
        assertThatThrownBy(() -> types.run(PURGE, ORDERS, etag)).isInstanceOf(StalePreviewException.class);
        assertThatThrownBy(() -> types.run(PURGE, ORDERS, null)).isInstanceOf(IllegalArgumentException.class);

        assertThat(service.purged).isEmpty();
    }

    /** The state key of some types is a hash over a stored password, which must not leave to be tried against guesses. */
    @Test
    void theEtagIsKeyedAndOneUsersDoesNotRunForAnother() {
        OperationTypes.Plan plan = types.preview(PURGE, ORDERS);
        assertThat(types.preview(PURGE, ORDERS).etag()).isEqualTo(plan.etag());
        assertThat(plan.effect().etag()).doesNotContain(state.etag);

        signIn(GateTestKit.SERVICE_PERMISSION);

        assertThat(types.preview(PURGE, ORDERS).etag()).isNotEqualTo(plan.etag());
        assertThatThrownBy(() -> types.run(PURGE, ORDERS, plan.etag())).isInstanceOf(StalePreviewException.class);
        assertThat(service.purged).isEmpty();
    }

    @Test
    void aCallerWithoutThePermissionLearnsNothing() {
        signIn(Permissions.CLUSTER_READ);

        assertThatThrownBy(() -> types.preview(PURGE, ORDERS)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> types.run(PURGE, ORDERS, "guess")).isInstanceOf(AccessDeniedException.class);
        assertThat(service.purged).isEmpty();
    }

    @Test
    void whatTheServerWorksOutCannotBeSent() {
        assertThatThrownBy(() -> types.preview(PURGE, Map.of("queue", "orders", "secret", "hunter2")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("secret")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void aTypeThatIsNotPublishedReadsLikeOneThatDoesNotExist() {
        assertThat(operations.forType("test.token")).isPresent();
        assertThatThrownBy(() -> types.preview("test.token", Map.of("name", "ci")))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Operation type test.token does not exist.");
        assertThatThrownBy(() -> types.preview("no.such", ORDERS))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Operation type no.such does not exist.");
    }
}
