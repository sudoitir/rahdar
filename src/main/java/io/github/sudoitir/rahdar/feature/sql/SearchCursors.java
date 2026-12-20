package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The cursor that lets an operator load the next rows of a search that stopped at its row cap. It holds the rows each node of each cluster delivered and the instant the first run took as now. It is sealed with the
 * instance's secret key and bound to the operator and the exact text of the search, so it is opaque, cannot be
 * edited, and cannot be carried to another search or another user. Any replica can open one, until
 * {@code rahdar.sql.cursor-ttl} has passed since it was issued.
 */
@Component
@RequiredArgsConstructor
public class SearchCursors {

    private final SecretVault vault;
    private final SqlProperties properties;
    private final Clock clock;

    /**
     * Where a search stopped.
     *
     * @param delivered the rows each node of each cluster has delivered so far, under
     *     {@link EstateQueryCoordinator#position}; clusters and nodes are read in parallel, so only a count per node
     *     says which rows a re-run has already sent
     * @param pinnedAt the moment the first run took as "now", in epoch milliseconds, so a relative time clause reads
     *     the same window again
     */
    public record Continuation(Map<String, Long> delivered, long pinnedAt) {

        public Continuation {
            delivered = Map.copyOf(delivered);
        }

        /** The rows already delivered, over every cluster. */
        public long total() {
            return delivered.values().stream().mapToLong(Long::longValue).sum();
        }
    }

    /** A cursor that continues {@code query} for {@code owner} from {@code at}. */
    public String issue(String owner, String query, Continuation at) {
        String counts = at.delivered().entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining(","));
        byte[] blob = vault.seal(aad(owner, query), at.pinnedAt() + ":" + clock.millis() + ":" + counts);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(blob);
    }

    /**
     * Where the search stopped.
     *
     * @throws InvalidCursorException when the cursor is not one this instance issued to this operator for this text, or
     *     is older than the cursor time to live
     */
    public Continuation redeem(String owner, String query, String cursor) {
        try {
            byte[] blob = Base64.getUrlDecoder().decode(cursor);
            String[] parts = vault.open(aad(owner, query), blob).split(":", 3);
            long pinnedAt = Long.parseLong(parts[0]);
            long issuedAt = Long.parseLong(parts[1]);
            Map<String, Long> delivered = new LinkedHashMap<>();
            for (String entry : parts[2].isEmpty() ? new String[0] : parts[2].split(",")) {
                String[] pair = entry.split("=");
                long rows = Long.parseLong(pair[1]);
                if (rows < 0) {
                    throw new InvalidCursorException();
                }
                String[] position = pair[0].split("/");
                UUID.fromString(position[0]);
                UUID.fromString(position[1]);
                delivered.put(pair[0], rows);
            }
            if (clock.millis() - issuedAt > properties.cursorTtl().toMillis()) {
                throw new InvalidCursorException();
            }
            return new Continuation(delivered, pinnedAt);
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException | SecretVault.SecretDecryptException e) {
            throw new InvalidCursorException();
        }
    }

    private static String aad(String owner, String query) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(query.getBytes(StandardCharsets.UTF_8));
            return "sql-cursor:" + owner + ":" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
