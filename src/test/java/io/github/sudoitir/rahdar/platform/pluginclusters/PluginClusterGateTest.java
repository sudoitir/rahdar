package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.DeleteParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.MoveParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.RegisterParams;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService.UpdateParams;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Changes of a plugin's clusters through the approval gate, which is a stand-in as in {@code ClusterGateTest}. */
@ExtendWith(AdminAuthenticationExtension.class)
class PluginClusterGateTest extends PluginClusterTestBase {

    @MockitoBean
    OperationGate gate;

    @Autowired
    PluginClusterService clusters;

    @Autowired
    PluginClusterStore store;

    @Autowired
    GatedOperation<RegisterParams> pluginClusterRegisterOperation;

    @Autowired
    GatedOperation<UpdateParams> pluginClusterUpdateOperation;

    @Autowired
    GatedOperation<MoveParams> pluginClusterMoveOperation;

    @Autowired
    GatedOperation<DeleteParams> pluginClusterDeleteOperation;

    @BeforeEach
    void start() throws Exception {
        activate("1.0.0", true, "");
    }

    @SuppressWarnings("unchecked")
    private void allows() {
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
    }

    private void holds() {
        doThrow(new OperationHeldException(
                        UUID.randomUUID(), "held", Instant.now().plus(Duration.ofHours(1))))
                .when(gate)
                .run(any(), any());
    }

    private Object held() {
        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(gate).run(operation.capture(), any());
        Mockito.reset(gate);
        return operation.getValue().params();
    }

    private PluginClusterRegistration registration() {
        return new PluginClusterRegistration(
                id + ":service",
                "invoices",
                "Pays.",
                null,
                "basic",
                Map.of("address", "http://127.0.0.1:" + service.getAddress().getPort(), "auth.username", "rahdar"),
                Map.of("auth.password", "right"),
                null);
    }

    private long registered() {
        Long rows = jdbc.queryForObject(
                "SELECT count(*) FROM plugin_cluster WHERE plugin_id = ? AND name = 'invoices'", Long.class, id);
        return rows == null ? 0 : rows;
    }

    @Test
    void aHeldRegistrationChangesNothingShowsNoSecretAndReplaysOnce() {
        holds();
        PluginClusterRegistration wanted = registration();
        assertThatThrownBy(() -> clusters.register(wanted)).isInstanceOf(OperationHeldException.class);
        assertThat(registered()).isZero();

        RegisterParams params = (RegisterParams) held();
        assertThat(CanonicalJson.write(params)).as("it can be held").isNotBlank();
        assertThat(pluginClusterRegisterOperation.redactedPaths()).contains("/secrets", "/config");
        assertThat(pluginClusterRegisterOperation.display(params))
                .contains(DisplayRow.of("auth.username", "rahdar"))
                .noneSatisfy(row -> assertThat(row.toString()).contains("right"));
        RegisterParams keyed = new RegisterParams(
                params.kind(),
                params.name(),
                null,
                null,
                "basic",
                "{\"address\":\"http://svc.example/?key=hunter2\"}",
                Map.of(),
                null);
        assertThat(pluginClusterRegisterOperation.display(keyed).toString())
                .contains("svc.example")
                .doesNotContain("hunter2");

        allows();
        pluginClusterRegisterOperation.replay(params);
        assertThat(registered()).isEqualTo(1);
    }

    @Test
    void aHeldEditNamesASecretAndNotItsValue() {
        holds();
        PluginClusterEdit edit =
                new PluginClusterEdit(0, "invoices", null, null, null, Map.of("auth.password", "right"), null);
        assertThatThrownBy(() -> clusters.update(clusterId, edit)).isInstanceOf(OperationHeldException.class);
        assertThat(registered()).isZero();

        UpdateParams params = (UpdateParams) held();
        assertThat(pluginClusterUpdateOperation.display(params))
                .extracting(DisplayRow::label)
                .containsExactly("Name", "auth.password");
        assertThat(pluginClusterUpdateOperation.display(params).toString()).doesNotContain("right");
        assertThat(pluginClusterUpdateOperation.traits(params)).isEqualTo(Set.of(Trait.ACCESS_CONTROL));

        allows();
        pluginClusterUpdateOperation.replay(params);
        assertThat(registered()).isEqualTo(1);
        assertThatThrownBy(() -> pluginClusterUpdateOperation.replay(params))
                .as("it was for the cluster as it was")
                .isInstanceOf(StalePreviewException.class);
    }

    @Test
    void anotherAddressCouldLeaveThePolicies() {
        UpdateParams params =
                new UpdateParams(clusterId, 0, null, null, null, "{\"address\":\"http://x\"}", null, null);
        assertThat(pluginClusterUpdateOperation.traits(params))
                .isEqualTo(Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY));
        assertThat(pluginClusterUpdateOperation.scope(params)).isEqualTo(OperationScope.cluster(clusterId, null));
    }

    @Test
    void aHeldMoveAndRemovalChangeNothingAndReplay() {
        UUID environment = UUID.randomUUID();
        jdbc.update("INSERT INTO environment (id, name) VALUES (?, ?)", environment, "env-" + environment);
        try {
            holds();
            assertThatThrownBy(() -> clusters.move(clusterId, environment)).isInstanceOf(OperationHeldException.class);
            MoveParams move = (MoveParams) held();
            assertThat(store.in(environment)).isEmpty();
            allows();
            MoveParams fromElsewhere = new MoveParams(clusterId, UUID.randomUUID(), environment, move.revision());
            assertThatThrownBy(() -> pluginClusterMoveOperation.replay(fromElsewhere))
                    .as("its environment was deleted meanwhile")
                    .isInstanceOf(StalePreviewException.class);
            pluginClusterMoveOperation.replay(move);
            assertThat(store.in(environment)).hasSize(1);

            Mockito.reset(gate);
            holds();
            assertThatThrownBy(() -> clusters.delete(clusterId)).isInstanceOf(OperationHeldException.class);
            DeleteParams removal = (DeleteParams) held();
            assertThat(store.isRegistered(clusterId)).isTrue();
            assertThat(pluginClusterDeleteOperation.traits(removal)).contains(Trait.DESTRUCTIVE);
            allows();
            pluginClusterDeleteOperation.replay(removal);
            assertThat(store.isRegistered(clusterId)).isFalse();
        } finally {
            jdbc.update("DELETE FROM environment WHERE id = ?", environment);
        }
    }
}
