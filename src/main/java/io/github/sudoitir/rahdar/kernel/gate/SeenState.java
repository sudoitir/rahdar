package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The state a change was asked for against. A change carries what it saw in its parameters: the estimate names the state
 * there is now, so a held request is refused once it moved, and the change itself compares the two again in the
 * transaction that writes.
 */
public final class SeenState {

    private SeenState() {}

    /** A key that differs whenever the state does; {@code null} is the state of something that is not there. */
    public static String key(Record state) {
        if (state == null) {
            return "absent";
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(CanonicalJson.write(state).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from this JVM", e);
        }
    }

    /**
     * Refuses the change when what it acts on is no longer what it saw. The two are compared as they are written: a held
     * change was, which normalises its text, so a name in another Unicode form is still the same name.
     */
    public static void requireSame(Record seen, Record now) {
        requireSameKey(key(seen), key(now));
    }

    /**
     * {@link #requireSame} for a change that carries only the key of what it saw. One held by a release that did not
     * carry it has none, and is as safe as it was then: its request was compared before it ran.
     */
    public static void requireSameKey(String seen, String now) {
        if (seen != null && !seen.equals(now)) {
            throw stale();
        }
    }

    /** The refusal of a change whose object is no longer what it saw. */
    public static StalePreviewException stale() {
        return new StalePreviewException(
                "What this changes was changed in the meantime, so nothing was changed. Look at it again.");
    }
}
