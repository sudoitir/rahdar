package io.github.sudoitir.rahdar.kernel.security;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * One place that keeps {@link SecretVault} blobs, for a key rotation to sweep (ADR-0132 D5). The module that owns
 * the storage contributes one bean; the kernel never learns which tables exist.
 *
 * <p>The KEK version of a blob is the big-endian int32 at bytes 1..4 ({@link #versionOf}). A value that is not a
 * well-formed blob (another format, too short) has no version: it is in no count and no sweep, and never an error.
 */
public interface SealedStore {

    /** Names the store in a rotation's error; never a value. */
    String name();

    /** How many blobs are wrapped under a version below {@code version}. */
    long countBelow(int version);

    /**
     * Re-wraps up to {@code limit} blobs wrapped under a version below {@code targetVersion} with {@code rewrap},
     * walking the primary key in order from just after {@code after} ({@code null} starts at
     * the beginning), so a pass reads each row once. A row is updated only if its bytes are still the ones read, so a
     * concurrent writer wins and the row is picked up by the next pass.
     *
     * @return the rows updated and where to continue
     * @throws RewrapException when a blob cannot be re-wrapped
     */
    Batch rewrapBatch(Object after, int targetVersion, int limit, UnaryOperator<byte[]> rewrap);

    /**
     * @param updated the rows re-wrapped
     * @param last the key to pass as {@code after} for the next batch, or {@code null} when the store is exhausted
     */
    record Batch(int updated, Object last) {}

    /** How many blobs each KEK version protects. */
    Map<Integer, Long> countByVersion();

    /**
     * The first {@link SecretVault#MIN_BLOB_BYTES} bytes, which hold the wrapped data key, of up to {@code limit} blobs
     * wrapped under {@code version}, the last by primary key first, to see whether the keys of this installation open
     * them. A store of short-lived copies may leave it empty.
     */
    default List<byte[]> sample(int version, int limit) {
        return List.of();
    }

    /** Whether Rahdar reaches no broker without what is kept here, so that a key that opens none of it is the wrong one. */
    default boolean reachesBrokers() {
        return false;
    }

    /** SQL for the KEK version of the {@code bytea} expression {@code sealed}; null unless it is a well-formed blob. */
    static String versionOf(String sealed) {
        return "(CASE WHEN length(" + sealed + ") >= " + SecretVault.MIN_BLOB_BYTES + " AND get_byte(" + sealed
                + ", 0) = 1 THEN (get_byte(" + sealed + ", 1)::bigint << 24) | (get_byte(" + sealed
                + ", 2) << 16) | (get_byte(" + sealed + ", 3) << 8) | get_byte(" + sealed + ", 4) END)";
    }
}
