package io.github.sudoitir.rahdar.kernel.core;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Why a list may be shorter than the truth (ADR-0303). An envelope carries these beside its rows; one that carries none
 * is not known to leave anything out. A row the caller's own permissions hide is never a gap.
 *
 * @param certain whether something is known to be missing, such as the rows of a node that did not answer; false where
 *     the account sees only what it was granted, which may be everything there is
 */
public record ListGap(
        @Schema(
                requiredMode = REQUIRED,
                description = "True when rows are known to be missing, false when they may be.")
        boolean certain,

        @Schema(requiredMode = REQUIRED, description = "Why, as a sentence to show as it is.")
        String reason,

        @Schema(nullable = true, description = "What to allow the cluster's account; null when no right would help.")
        String grant,

        @Schema(nullable = true, description = "The command or configuration that allows it, when there is one.")
        String snippet) {

    /** What {@code gaps} is, for every envelope that has it. */
    public static final String GAPS =
            "Why this list may be shorter than the truth. Absent when nothing is known to be left out.";

    /** Rows known to be missing, which no right of the account would bring back. */
    public static ListGap missing(String reason) {
        return new ListGap(true, reason, null, null);
    }
}
