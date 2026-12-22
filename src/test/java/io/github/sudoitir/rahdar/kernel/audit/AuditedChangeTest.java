package io.github.sudoitir.rahdar.kernel.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/** The outcome of a change to Rahdar's own tables is recorded once its transaction has ended, never before. */
class AuditedChangeTest {

    private final AuditService audit = mock(AuditService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final AuditedChange changes = new AuditedChange(audit, new TransactionTemplate(transactions));

    @Test
    void successIsRecordedAfterTheCommitWithWhatItAffected() {
        List<String> done = changes.run(event, () -> List.of("a", "b"), List::size);

        assertThat(done).containsExactly("a", "b");
        InOrder order = inOrder(transactions, audit);
        order.verify(transactions).commit(any());
        order.verify(audit).succeed(event, 2);
    }

    @Test
    void aCommitThatFailsIsAFailureAndNeverASuccess() {
        doThrow(new TransactionSystemException("no")).when(transactions).commit(any());

        assertThatThrownBy(() -> changes.run(event, () -> "done")).isInstanceOf(TransactionSystemException.class);

        verify(audit).fail(event, "TransactionSystemException");
        verify(audit, never()).succeed(any(), anyLong());
    }

    @Test
    void aRefusalKeepsItsWordsAndADatabaseErrorDoesNotQuoteItsValues() {
        assertThatThrownBy(() -> changes.run(event, () -> {
                    throw new NotFoundException("rule", 7);
                }))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> changes.run(event, () -> {
                    throw new DataIntegrityViolationException("Key (selector)=(s3cret) already exists");
                }))
                .isInstanceOf(DataIntegrityViolationException.class);

        verify(audit).fail(event, "rule 7 does not exist.");
        verify(audit).fail(event, "DataIntegrityViolationException");
    }
}
