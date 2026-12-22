package io.github.sudoitir.rahdar.platform.governance;

import java.util.Comparator;

/**
 * How much of a value a masking rule or a detector keeps from readers. {@code DROP} and {@code REDACT} show equally
 * little. A credential is hidden from everyone; a value of any other class is shown to who may read messages in clear.
 */
record Hiding(boolean credential, int strength) {

    /** The strictest first. */
    static final Comparator<Hiding> STRICTEST = Comparator.comparing(Hiding::credential)
            .thenComparingInt(Hiding::strength)
            .reversed();

    static Hiding of(DataClass dataClass, Action action) {
        return new Hiding(
                dataClass == DataClass.CREDENTIAL,
                switch (action) {
                    case CLEAR -> 0;
                    case PARTIAL -> 1;
                    case REDACT, DROP -> 2;
                });
    }

    /** Whether no reader sees more of a value under this than under {@code other}. */
    boolean atLeast(Hiding other) {
        return (credential || !other.credential) && strength >= other.strength;
    }
}
