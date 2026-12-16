package io.github.sudoitir.rahdar.feature.transfer.internal.persistence;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code transfer_copied}: per run, the source ids that may be on the target already. One statement
 * per batch, whatever its size.
 *
 * <ul>
 *   <li>A copy records the ids it has delivered (transfer design D2), so a resumed copy skips them.
 *   <li>A move records a batch's staging ids before the target commit and removes them once staging
 *       has let them go (design D1). What is left is a batch whose commit Rahdar did not see
 *       finish, so a return to source must not put those messages back unasked. It is at most a
 *       batch or two.
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class TransferLedger {

    private final JdbcClient jdbc;

    /** The id as the row holds it: the text of the id, or the number of a row written before the text column. */
    private static final String REF = "COALESCE(message_ref, message_id::text)";

    public void recordCopied(UUID runId, List<String> messageIds) {
        if (messageIds.isEmpty()) {
            return;
        }
        jdbc.sql("INSERT INTO transfer_copied (message_id, message_ref, run_id)"
                        + " SELECT CASE WHEN r ~ '^[0-9]{1,18}$' THEN r::bigint END, r, ?"
                        + " FROM unnest(?::text[]) AS r ON CONFLICT DO NOTHING")
                .params(runId, messageIds.toArray(String[]::new))
                .update();
    }

    /** The ids among {@code messageIds} already copied by this run. */
    public Set<String> known(UUID runId, List<String> messageIds) {
        if (messageIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT " + REF + " FROM transfer_copied WHERE run_id = ?" + " AND " + REF
                        + " = ANY(?::text[])")
                .params(runId, messageIds.toArray(String[]::new))
                .query(String.class)
                .list());
    }

    /** Every id recorded for this run. For a move's in-doubt ids, which are at most a batch or two. */
    public Set<String> all(UUID runId) {
        return new HashSet<>(jdbc.sql("SELECT " + REF + " FROM transfer_copied WHERE run_id = ?")
                .param(runId)
                .query(String.class)
                .list());
    }

    public void remove(UUID runId, Collection<String> messageIds) {
        if (messageIds.isEmpty()) {
            return;
        }
        jdbc.sql("DELETE FROM transfer_copied WHERE run_id = ? AND " + REF + " = ANY(?::text[])")
                .params(runId, messageIds.toArray(String[]::new))
                .update();
    }

    public long count(UUID runId) {
        return jdbc.sql("SELECT count(*) FROM transfer_copied WHERE run_id = ?")
                .param(runId)
                .query(Long.class)
                .single();
    }

    public void forget(UUID runId) {
        jdbc.sql("DELETE FROM transfer_copied WHERE run_id = ?").param(runId).update();
    }
}
