package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.platform.broker.RelayFailedException;
import java.util.function.Supplier;

/**
 * Whose words the reason a run ended is in. A transfer between clusters is audited on both, and each of its events is
 * read by those who may read that cluster, so neither repeats what the other cluster answered. The run keeps the reason
 * whole, for those who may read both.
 *
 * <p>The two events never say the same: an error that stands on both is taken for one that may tell of either cluster,
 * and is not shown to who may read only one of them.
 */
enum CauseOf {
    /** Rahdar's own words, which name nothing on either cluster. */
    NEITHER,
    SOURCE,
    TARGET,
    /** A failure that does not say which of the two it came from. */
    EITHER;

    String onSource(String reason, boolean acrossClusters) {
        if (reason == null || !acrossClusters || this == SOURCE) {
            return reason;
        }
        return this == TARGET ? told() : "On the source: " + (this == EITHER ? told() : reason);
    }

    String onTarget(String reason, boolean acrossClusters) {
        if (reason == null || !acrossClusters || this == TARGET) {
            return reason;
        }
        return this == SOURCE ? told() : "On the target: " + (this == EITHER ? told() : reason);
    }

    /** Whether one of the two events tells the reason. */
    boolean audited(boolean acrossClusters) {
        return this != EITHER || !acrossClusters;
    }

    private String told() {
        return switch (this) {
            case SOURCE -> "The source cluster stopped the run. The transfer says why.";
            case TARGET -> "The target cluster stopped the run. The transfer says why.";
            default -> "One of the two clusters failed the run. The transfer says why.";
        };
    }

    /** Remembers which cluster was being asked when a call failed. One run uses it, on its own thread. */
    static final class Calls {
        private RuntimeException failure;
        private CauseOf side;

        <T> T source(Supplier<T> call) {
            return ask(SOURCE, call);
        }

        <T> T target(Supplier<T> call) {
            return ask(TARGET, call);
        }

        private <T> T ask(CauseOf asked, Supplier<T> call) {
            try {
                return call.get();
            } catch (RuntimeException e) {
                failure = e;
                side = asked;
                throw e;
            }
        }

        /** Whose failure this is: of the cluster that was asked when it was thrown, and otherwise nobody knows. */
        CauseOf of(Exception e) {
            if (e instanceof RelayFailedException relay) {
                return relay.side() == RelayFailedException.Side.SOURCE ? SOURCE : TARGET;
            }
            return e == failure ? side : EITHER;
        }
    }
}
