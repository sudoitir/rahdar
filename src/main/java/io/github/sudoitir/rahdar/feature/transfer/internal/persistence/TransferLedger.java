package io.github.sudoitir.rahdar.feature.transfer.internal.persistence;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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

    /** The id as the row holds it: its text, or the number of a row written before the text column. */
    private static final String REF = "COALESCE(message_ref, message_id::text)";

    /** Rows whose id is one of these: by text where the row has it, by number where it does not. */
    private static final String IDS_IN =
            "(message_ref = ANY(?::text[]) OR (message_ref IS NULL AND message_id = ANY(?::bigint[])))";

    /** A message id that is a number keeps it as the row's key; any other id is keyed by a hash of it. */
    public static long keyOf(String id) {
        if (id.matches("[0-9]{1,18}")) {
            return Long.parseLong(id);
        }
        byte[] digest = sha256(id.getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.wrap(digest, 0, Long.BYTES).getLong();
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256.", e);
        }
    }

    /**
     * Records the ids as copied. An id already recorded is left as it is, but only when the row there is the same id:
     * two ids that share a key (a hash collision, or a hash that equals a number) would otherwise make a message look
     * copied that never was, so the run fails instead.
     *
     * @throws IllegalStateException when a recorded id is a different id with the same key
     */
    public void recordCopied(UUID runId, List<String> messageIds) {
        if (messageIds.isEmpty()) {
            return;
        }
        String[] refs = messageIds.toArray(String[]::new);
        Long[] keys = messageIds.stream().map(TransferLedger::keyOf).toArray(Long[]::new);
        int inserted = jdbc.sql("INSERT INTO transfer_copied (message_id, message_ref, run_id)"
                        + " SELECT t.k, t.r, ? FROM unnest(?::bigint[], ?::text[]) AS t(k, r)"
                        + " ON CONFLICT DO NOTHING")
                .params(runId, keys, refs)
                .update();
        if (inserted < messageIds.stream().distinct().count()) {
            requireSameIds(runId, messageIds);
        }
    }

    /** Fails when a recorded row with the key of an id holds another id. */
    private void requireSameIds(UUID runId, List<String> messageIds) {
        Map<Long, String> asked = new HashMap<>();
        for (String id : messageIds) {
            asked.put(keyOf(id), id);
        }
        List<Map.Entry<Long, String>> recorded = jdbc.sql("SELECT message_id, " + REF
                        + " FROM transfer_copied WHERE run_id = ? AND message_id = ANY(?::bigint[])")
                .params(runId, asked.keySet().toArray(Long[]::new))
                .query((rs, row) -> Map.entry(rs.getLong(1), rs.getString(2)))
                .list();
        for (Map.Entry<Long, String> row : recorded) {
            String ours = asked.get(row.getKey());
            if (!row.getValue().equals(ours)) {
                throw new IllegalStateException("Message ids '" + ours + "' and '" + row.getValue()
                        + "' share the transfer key " + row.getKey()
                        + ", so one of them cannot be recorded as copied. The run stops rather than skip a message.");
            }
        }
    }

    /** The ids among {@code messageIds} already copied by this run. */
    public Set<String> known(UUID runId, List<String> messageIds) {
        if (messageIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT " + REF + " FROM transfer_copied WHERE run_id = ? AND " + IDS_IN)
                .params(runId, messageIds.toArray(String[]::new), numbers(messageIds))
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
        jdbc.sql("DELETE FROM transfer_copied WHERE run_id = ? AND " + IDS_IN)
                .params(runId, messageIds.toArray(String[]::new), numbers(messageIds))
                .update();
    }

    /** The ids that are numbers, as rows written before the text column hold them. */
    private static Long[] numbers(Collection<String> messageIds) {
        return messageIds.stream()
                .filter(id -> id.matches("[0-9]{1,18}"))
                .map(Long::valueOf)
                .toArray(Long[]::new);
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
