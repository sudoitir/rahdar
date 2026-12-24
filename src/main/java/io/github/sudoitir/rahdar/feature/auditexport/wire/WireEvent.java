package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.time.Instant;

/**
 * One entry as a security tool receives it: an audit record, or a GAP that says records are missing.
 *
 * @param seq the entry's number in the chain, by which a receiver drops duplicates; 0 for one that is not on the chain (a
 *     GAP that only this destination gets, a test)
 * @param eventId the audit record's id; null for a GAP and an ANCHOR
 * @param body canonical JSON, embedded as it is, so its bytes stay the ones that were hashed
 */
public record WireEvent(long seq, Kind kind, Instant ts, String eventId, String body, String hash, String prevHash) {

    public enum Kind {
        EVENT,
        GAP,
        ANCHOR
    }

    /**
     * What a receiver tells entries apart by. The number alone would not do: every chain begins at 1, so two installations
     * that send to one place, or one that was restored from a backup, use the same numbers for different records.
     */
    String id() {
        return (seq > 0 ? seq : "r") + "-" + hash;
    }

    String json() {
        return "{\"seq\":" + seq
                + ",\"kind\":\"" + kind + "\""
                + ",\"ts\":" + WireJson.quote(ts.toString())
                + ",\"eventId\":" + (eventId == null ? "null" : WireJson.quote(eventId))
                + ",\"hash\":" + WireJson.quote(hash)
                + ",\"prevHash\":" + WireJson.quote(prevHash)
                + ",\"body\":" + body + "}";
    }

    /** The content is an audit record, so it is never printed. */
    @Override
    public String toString() {
        return "WireEvent[seq=" + seq + ", kind=" + kind + "]";
    }
}
