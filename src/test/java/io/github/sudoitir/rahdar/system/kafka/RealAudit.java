package io.github.sudoitir.rahdar.system.kafka;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.internal.AuditRowWriter;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real {@link AuditService} over a writer a test can read, so what a change puts in its audit row is what the
 * writer was given, after the service's own masking.
 */
final class RealAudit {

    static final long ID = 42L;

    private RealAudit() {}

    static AuditService over(AuditRowWriter writer) {
        AuditService real = spy(new AuditService(
                writer,
                mock(PartitionProvisioner.class),
                mock(AuditEventRepository.class),
                JsonMapper.builder().build(),
                mock(ScopeHierarchy.class),
                mock(ObjectProvider.class)));
        AuditEvent event = mock(AuditEvent.class);
        when(event.getId()).thenReturn(ID);
        doReturn(event).when(real).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        return real;
    }
}
