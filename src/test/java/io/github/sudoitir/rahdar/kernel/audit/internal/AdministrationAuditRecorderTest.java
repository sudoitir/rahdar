package io.github.sudoitir.rahdar.kernel.audit.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** An access change is recorded as done only once it is committed. */
class AdministrationAuditRecorderTest {

    interface Commit {
        void now();
    }

    private final AuditService audit = mock(AuditService.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final Commit commit = mock(Commit.class);
    private final AdministrationAuditRecorder recorder =
            new AdministrationAuditRecorder(audit, mock(ActorResolver.class));

    private final TransactionTemplate transactions = new TransactionTemplate(new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            // nothing to open
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commit.now();
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            // nothing to undo
        }
    });

    @BeforeEach
    void begins() {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(event);
    }

    private void change() {
        recorder.changed("ROLE_UPDATE", "role", "ops", null);
    }

    @Test
    void successIsRecordedAfterTheCommit() {
        transactions.executeWithoutResult(status -> change());

        InOrder order = inOrder(commit, audit);
        order.verify(commit).now();
        order.verify(audit).succeed(event, 1);
    }

    @Test
    void aCommitThatFailsIsNeverASuccess() {
        doThrow(new TransactionSystemException("no")).when(commit).now();

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> change()))
                .isInstanceOf(TransactionSystemException.class);

        verify(audit, never()).succeed(any(), anyLong());
    }

    @Test
    void outsideATransactionItIsRecordedAtOnce() {
        change();

        verify(audit).succeed(event, 1);
    }
}
