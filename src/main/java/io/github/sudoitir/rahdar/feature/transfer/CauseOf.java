package io.github.sudoitir.rahdar.feature.transfer;

/**
 * Whose words the reason a run ended is in. A transfer between clusters is audited on both, and each of its events is
 * read by those who may read that cluster, so neither repeats what the other cluster answered. The run keeps the reason
 * whole, for those who may read both.
 */
enum CauseOf {
    /** Rahdar's own words, which name nothing on either cluster. */
    NEITHER,
    SOURCE,
    TARGET,
    /** A failure that does not say which of the two it came from. */
    EITHER;

    String onSource(String reason, boolean acrossClusters) {
        return acrossClusters && (this == TARGET || this == EITHER) ? told() : reason;
    }

    String onTarget(String reason, boolean acrossClusters) {
        return acrossClusters && (this == SOURCE || this == EITHER) ? told() : reason;
    }

    private String told() {
        return switch (this) {
            case SOURCE -> "The source cluster stopped the run. The transfer says why.";
            case TARGET -> "The target cluster stopped the run. The transfer says why.";
            default -> "One of the two clusters failed the run. The transfer says why.";
        };
    }
}
