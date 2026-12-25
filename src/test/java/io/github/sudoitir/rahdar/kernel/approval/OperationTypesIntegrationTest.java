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
import io.github.sudoitir.rahdar.kernel.security.SettingsPermissions;
import io.github.sudoitir.rahdar.kernel.settings.SettingsInvalidException;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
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
    SettingsService settings;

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

    private void signIn(String... permissions) {
        Set<Grant> grants = Set.of(new Grant(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, Set.of(permissions)));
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

    /** The etag leaves out how much a queue holds, so whoever agreed to a number can have it kept. */
    @Test
    void nothingRunsWhenItWouldNowTouchMoreThanWasAgreed() {
        OperationTypes.Plan plan = types.preview(PURGE, ORDERS);
        long shown = plan.effect().count();
        long before = state.count;
        try {
            state.count = before + 1;
            assertThatThrownBy(() -> types.run(PURGE, ORDERS, plan.etag(), shown))
                    .isInstanceOf(StalePreviewException.class)
                    .hasMessageContaining(Long.toString(shown + 1))
                    .hasMessageContaining(Long.toString(shown));
            assertThat(service.purged).isEmpty();

            types.run(PURGE, ORDERS, plan.etag(), shown + 1);
            assertThat(service.purged).containsExactly("orders");
        } finally {
            state.count = before;
        }
    }

    @Test
    void aSizeThatIsNotKnownCannotBeHeldToANumber() {
        OperationTypes.Plan plan = types.preview(PURGE, ORDERS);
        try {
            state.countUnknown = true;
            assertThatThrownBy(() -> types.run(PURGE, ORDERS, plan.etag(), 1000L))
                    .isInstanceOf(StalePreviewException.class)
                    .hasMessageContaining("not known");
            assertThat(service.purged).isEmpty();
            assertThat(types.preview(PURGE, ORDERS).effect().countUnknown()).isTrue();

            types.run(PURGE, ORDERS, plan.etag());
            assertThat(service.purged).containsExactly("orders");
        } finally {
            state.countUnknown = false;
        }
    }

    @Test
    void settingsChangeByTypeWithThePermissionAndTheChecksOfTheirOwnPage() {
        Map<String, Object> change = Map.of("changes", List.of(Map.of("key", BrokerSettings.BULK_CAP, "value", "777")));
        assertThatThrownBy(() -> types.preview("settings.apply", change)).isInstanceOf(AccessDeniedException.class);

        signIn(SettingsPermissions.SETTINGS_WRITE);
        assertThatThrownBy(() -> types.preview("settings.apply", change))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining(SettingsPermissions.SETTINGS_READ);

        signIn(SettingsPermissions.SETTINGS_WRITE, SettingsPermissions.SETTINGS_READ);
        assertThatThrownBy(() -> types.preview(
                        "settings.apply",
                        Map.of("changes", List.of(Map.of("key", BrokerSettings.BULK_CAP, "value", "many")))))
                .isInstanceOf(SettingsInvalidException.class);
        assertThatThrownBy(() -> types.preview(
                        "settings.apply", Map.of("changes", List.of(Map.of("key", BrokerSettings.BULK_CAP)))))
                .isInstanceOf(IllegalArgumentException.class);

        OperationTypes.Plan plan = types.preview("settings.apply", change);
        assertThat(plan.reversible()).isTrue();
        assertThat(settings.intValue(BrokerSettings.BULK_CAP)).isNotEqualTo(777);
        types.run("settings.apply", change, plan.etag());
        try {
            assertThat(settings.intValue(BrokerSettings.BULK_CAP)).isEqualTo(777);
        } finally {
            settings.reset(BrokerSettings.BULK_CAP);
        }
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
