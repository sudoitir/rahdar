package io.github.sudoitir.rahdar.feature.auditexport;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Where the chain is sent.
 *
 * @param secretNames the secrets that are stored
 * @param sealedAs names the stored secrets without saying anything about them; null when there are none
 * @param cursor the number of the last entry it has
 * @param skip an entry it gets a GAP for instead; null when there never was one
 */
public record AuditDestination(
        UUID id,
        String name,
        AuditDestinationKind kind,
        boolean enabled,
        AuditDestinationSettings settings,
        List<String> secretNames,
        String sealedAs,
        long cursor,
        Long skip,
        Instant createdAt,
        Instant updatedAt) {

    /** What a change is asked for against. How far it has come is no part of it. */
    record Facts(
            String name, AuditDestinationKind kind, boolean enabled, AuditDestinationSettings settings, String sealedAs) {}

    Facts facts() {
        return new Facts(name, kind, enabled, settings, sealedAs);
    }
}
