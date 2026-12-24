package io.github.sudoitir.rahdar.feature.auditexport;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Where the chain is sent.
 *
 * @param settings with the address up to the port; its path is a secret
 * @param secretNames the secrets that are stored, {@link #URL_PATH} among them when the address has a path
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

    /** The path and the query of the address, which often are the credential. */
    static final String URL_PATH = "urlPath";

    public boolean hasPath() {
        return secretNames.contains(URL_PATH);
    }

    /** The stored secrets without the path. */
    public List<String> credentialNames() {
        return secretNames.stream().filter(name -> !URL_PATH.equals(name)).toList();
    }

    /** What a change is asked for against. How far it has come is no part of it. */
    record Facts(
            String name,
            AuditDestinationKind kind,
            boolean enabled,
            AuditDestinationSettings settings,
            String sealedAs) {}

    Facts facts() {
        return new Facts(name, kind, enabled, settings, sealedAs);
    }
}
