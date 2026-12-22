package io.github.sudoitir.rahdar.kernel.audit;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a change to Rahdar's own tables in one transaction and records its outcome once that has ended. {@link
 * AuditService} commits an outcome on its own, so one written inside the transaction would say success for a change
 * whose commit then failed.
 */
@Component
@RequiredArgsConstructor
public class AuditedChange {

    private final AuditService audit;
    private final TransactionTemplate transactions;

    /** {@link #run(AuditEvent, Supplier, ToLongFunction)} for a change of one thing. */
    public <T> T run(AuditEvent event, Supplier<T> change) {
        return run(event, change, _ -> 1);
    }

    /**
     * @param event begun before this is called, so it is there whatever happens
     * @param affected how many things the change affected, from its result
     */
    public <T> T run(AuditEvent event, Supplier<T> change, ToLongFunction<T> affected) {
        T result;
        try {
            result = transactions.execute(status -> change.get());
        } catch (RuntimeException e) {
            audit.fail(event, reason(e));
            throw e;
        }
        audit.succeed(event, affected.applyAsLong(result));
        return result;
    }

    /** The message of a refusal Rahdar worded itself; a database error can quote the values it was given. */
    private static String reason(RuntimeException e) {
        boolean worded = e instanceof ConflictException
                || e instanceof NotFoundException
                || e instanceof StalePreviewException
                || e instanceof IllegalArgumentException;
        return worded && e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }
}
