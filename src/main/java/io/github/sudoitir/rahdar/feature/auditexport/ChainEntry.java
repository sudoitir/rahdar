package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * One entry of the chain.
 *
 * @param seq its number; dense from 1
 * @param position the record's place in the trail; null for a GAP and an ANCHOR, like {@code eventId}
 * @param ts when the record was written, or the GAP or ANCHOR was added
 * @param prevHash the hash of the entry before it, {@link #GENESIS} for the first
 * @param body what is hashed: canonical JSON
 */
public record ChainEntry(
        long seq,
        AuditChainEntryKind kind,
        AuditPosition position,
        Long eventId,
        Instant ts,
        String prevHash,
        String hash,
        String body) {

    /** What the first entry links to. */
    static final String GENESIS = "0".repeat(64);

    static String hash(String prevHash, String body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((prevHash + "\n" + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from this JVM", e);
        }
    }
}
