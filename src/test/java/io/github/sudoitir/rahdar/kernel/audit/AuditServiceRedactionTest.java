package io.github.sudoitir.rahdar.kernel.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.internal.AuditRowWriter;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventEntity;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/**
 * Whatever a caller puts in an outcome's error or detail is masked on its way into the audit row, so no caller can
 * leave a credential in the trail by passing a broker's message through as it came.
 */
class AuditServiceRedactionTest {

    private final AuditRowWriter writer = mock(AuditRowWriter.class);
    private final PartitionProvisioner partitions = mock(PartitionProvisioner.class);
    private final AuditService audit = new AuditService(
            writer,
            partitions,
            mock(AuditEventRepository.class),
            JsonMapper.builder().build(),
            mock(ScopeHierarchy.class),
            mock(ObjectProvider.class));
    private final AuditEvent event = event();

    private static AuditEvent event() {
        AuditEvent event = mock(AuditEvent.class);
        when(event.getId()).thenReturn(7L);
        return event;
    }

    @Test
    void aFailureMessageIsMasked() {
        audit.fail(event, "The broker said: connect failed jdbc:postgresql://h/db?user=x&password=hunter2");

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(writer).fail(eq(7L), error.capture());
        assertThat(error.getValue()).doesNotContain("hunter2").contains("connect failed");
    }

    @Test
    void anInDoubtReasonAndAPartialFailureAreMasked() {
        audit.inDoubt(event, 1, "timed out, token=abc123secret", Map.of("cause", "password=hunter2"));
        audit.failPartial(event, 2, "stopped: password=hunter2");

        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(writer).inDoubt(eq(7L), eq(1L), reason.capture(), detail.capture());
        assertThat(detail.getValue()).contains("cause").doesNotContain("hunter2");
        assertThat(reason.getValue()).doesNotContain("abc123secret");
        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(writer).failPartial(eq(7L), anyLong(), error.capture());
        assertThat(error.getValue()).doesNotContain("hunter2");
    }

    @Test
    void aFinishMasksItsErrorAndItsDetail() {
        audit.finish(
                event,
                true,
                1,
                "refused: password=hunter2",
                Map.of("bindings", List.of(Map.of("cause", "denied, \"password\":\"hunter2\""))));

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(writer).finish(eq(7L), eq(true), eq(1L), error.capture(), detail.capture());
        assertThat(error.getValue()).doesNotContain("hunter2");
        assertThat(detail.getValue()).doesNotContain("hunter2").contains("bindings");
    }

    @Test
    void aRefusalReasonIsMaskedWhetherItClosesAnEventOrOpensOne() {
        audit.refuse(event, "The requester no longer holds it: password=hunter2");

        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(writer).refuse(eq(7L), reason.capture(), eq(1L));
        assertThat(reason.getValue()).doesNotContain("hunter2");

        when(partitions.retryingNoPartition(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
        when(writer.insert(any())).thenAnswer(call -> call.getArgument(0));

        AuditEvent opened = audit.refused(null, "REFUSED", "THING", "t", null, null, "denied: token=abc123secret");

        assertThat(((AuditEventEntity) opened).getError())
                .doesNotContain("abc123secret")
                .contains("denied");
    }

    @Test
    void textWithoutASecretAndANullPassThroughUnchanged() {
        audit.fail(event, "The cluster changed since the preview.");
        audit.finish(event, false, 1, null, null);

        verify(writer).fail(7L, "The cluster changed since the preview.");
        verify(writer).finish(7L, false, 1L, null, null);
    }
}
