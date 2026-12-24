package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.wire.WireEvent;
import java.time.Instant;
import java.util.Map;

/**
 * What a destination is sent. Entries go as they are. The others are not on the chain: they have the number 0 and the hash of
 * their content, and receivers know their fields, so none is added or renamed.
 */
final class DestinationMessages {

    private DestinationMessages() {}

    static WireEvent of(ChainEntry entry) {
        return new WireEvent(
                entry.seq(),
                WireEvent.Kind.valueOf(entry.kind().name()),
                entry.ts(),
                entry.eventId() == null ? null : entry.eventId().toString(),
                entry.body(),
                entry.hash(),
                entry.prevHash());
    }

    /** Entries that retention removed before the destination had them. */
    static WireEvent removed(Instant from, Instant to) {
        return gap(from, to, "Rahdar's retention removed these records before they could be sent.");
    }

    /** An entry that somebody decided to leave out. */
    static WireEvent skipped(ChainEntry entry) {
        return gap(
                entry.ts(),
                entry.ts(),
                "Entry " + entry.seq() + " was left out by an administrator, because this destination refused it.");
    }

    private static WireEvent gap(Instant from, Instant to, String reason) {
        return offTheChain(
                WireEvent.Kind.GAP,
                to,
                null,
                Map.of("from", from.toString(), "reason", reason, "replayed", true, "to", to.toString()));
    }

    static WireEvent test(Instant at) {
        return offTheChain(WireEvent.Kind.EVENT, at, "test", Map.of("at", at.toString(), "test", true));
    }

    private static WireEvent offTheChain(WireEvent.Kind kind, Instant ts, String eventId, Map<String, ?> content) {
        String body = Canonical.json(content);
        return new WireEvent(0, kind, ts, eventId, body, ChainEntry.hash("", body), "");
    }
}
