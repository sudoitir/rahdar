package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The cursor that lets an operator load the next rows of a search that stopped at its row cap. It is sealed with the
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

    /** A cursor that continues {@code query} for {@code owner} after the first {@code delivered} rows. */
    public String issue(String owner, String query, long delivered) {
        byte[] blob = vault.seal(aad(owner, query), delivered + ":" + clock.millis());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(blob);
    }

    /**
     * The rows already delivered.
     *
     * @throws InvalidCursorException when the cursor is not one this instance issued to this operator for this text, or
     *     is older than the cursor time to live
     */
    public long redeem(String owner, String query, String cursor) {
        try {
            byte[] blob = Base64.getUrlDecoder().decode(cursor);
            String[] parts = vault.open(aad(owner, query), blob).split(":");
            long delivered = Long.parseLong(parts[0]);
            long issuedAt = Long.parseLong(parts[1]);
            if (delivered < 0
                    || clock.millis() - issuedAt > properties.cursorTtl().toMillis()) {
                throw new InvalidCursorException();
            }
            return delivered;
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
