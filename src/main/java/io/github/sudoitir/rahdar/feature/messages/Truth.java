package io.github.sudoitir.rahdar.feature.messages;

/**
 * SQL's three truth values. A comparison with a value that is absent is {@link #UNKNOWN}, not false, and {@code NOT}
 * of unknown is still unknown, which is what a JMS selector does too — so a predicate means the same wherever the
 * split put it. A row is selected only when its whole predicate is {@link #TRUE}.
 */
public enum Truth {
    TRUE,
    FALSE,
    UNKNOWN;

    public static Truth of(boolean value) {
        return value ? TRUE : FALSE;
    }

    public Truth and(Truth other) {
        if (this == FALSE || other == FALSE) {
            return FALSE;
        }
        return this == TRUE && other == TRUE ? TRUE : UNKNOWN;
    }

    public Truth or(Truth other) {
        if (this == TRUE || other == TRUE) {
            return TRUE;
        }
        return this == FALSE && other == FALSE ? FALSE : UNKNOWN;
    }

    public Truth not() {
        return switch (this) {
            case TRUE -> FALSE;
            case FALSE -> TRUE;
            case UNKNOWN -> UNKNOWN;
        };
    }

    /** {@code NOT} when {@code negated}: the way a negated LIKE, IN or BETWEEN reads its positive form. */
    public Truth negatedIf(boolean negated) {
        return negated ? not() : this;
    }
}
