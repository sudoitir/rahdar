package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.kafka.schema.CompatibilityLevel;
import io.github.sudoitir.openbroker.kafka.schema.SchemaCatalog;
import io.github.sudoitir.openbroker.kafka.schema.SchemaType;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.operation.AttributeChange;
import io.github.sudoitir.openbroker.operation.Estimate;
import io.github.sudoitir.openbroker.operation.EtagBasis;
import io.github.sudoitir.openbroker.operation.PreconditionEnforcement;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaReviews.SchemaWriteParams;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** An approved apply checks the etag again, and writes nothing when the registry has moved. */
class KafkaSchemaApprovalTest {

    private final UUID cluster = UUID.randomUUID();
    private final SchemaCatalog catalog = mock(SchemaCatalog.class);
    private final KafkaSchemaRegistry registries = mock(KafkaSchemaRegistry.class);
    private final KafkaSchemaReviews reviews = new KafkaSchemaReviews(
            registries,
            mock(ClusterAccessGuard.class),
            mock(OperationGate.class),
            mock(AuditService.class),
            mock(ActorResolver.class));

    KafkaSchemaApprovalTest() {
        when(registries.call(eq(cluster), any())).thenAnswer(invocation -> {
            Function<SchemaCatalog, ?> call = invocation.getArgument(1);
            return call.apply(catalog);
        });
    }

    private static Preview preview(String etag) {
        return new Preview(
                List.of(new AttributeChange("note", Optional.empty(), Optional.of("moved"))),
                Set.of(),
                new Estimate(Count.exact(0), "{schema}"),
                etag,
                EtagBasis.CONFIGURATION,
                PreconditionEnforcement.CHECKED_BEFORE);
    }

    /** What is planned estimates to the very state it was planned from, for each of the four writes. */
    @Test
    void aPlannedWriteIsTheOneThatIsEstimated() {
        when(catalog.previewRegister("orders-value", SchemaType.AVRO, "{}")).thenReturn(preview("r"));
        when(catalog.previewCompatibility("orders-value", CompatibilityLevel.FULL))
                .thenReturn(preview("c"));
        when(catalog.previewCompatibilityDefault(CompatibilityLevel.NONE)).thenReturn(preview("d"));
        when(catalog.previewDelete("orders-value", true)).thenReturn(preview("x"));

        List<SchemaWriteParams> planned = List.of(
                reviews.planRegister(cluster, "orders-value", SchemaType.AVRO, "{}"),
                reviews.planCompatibility(cluster, "orders-value", CompatibilityLevel.FULL),
                reviews.planCompatibility(cluster, null, CompatibilityLevel.NONE),
                reviews.planDelete(cluster, "orders-value", true));

        assertThat(planned)
                .allSatisfy(p -> assertThat(reviews.estimate(p).etag()).isEqualTo(p.etag()));
        assertThat(planned).extracting(SchemaWriteParams::etag).doesNotHaveDuplicates();
        assertThat(planned.get(1).subject()).isEqualTo("orders-value");
        assertThat(planned.get(2).subject()).isNull();
        assertThat(planned.get(2).action()).isNotEqualTo(planned.get(1).action());
        assertThat(planned.get(3).permanent()).isTrue();
        verify(catalog, never()).register(any(), any(), any(), any());
    }

    @Test
    void aStaleEtagAfterApprovalWritesNothing() {
        when(catalog.previewRegister(any(), any(), any())).thenReturn(preview("now"));

        SchemaWriteParams held =
                new SchemaWriteParams(cluster, "register", "orders-value", "AVRO", "{}", null, null, "then");
        assertThatThrownBy(() -> reviews.replay(held)).isInstanceOf(StalePreviewException.class);
        verify(catalog, never()).register(any(), any(), any(), any());
    }
}
