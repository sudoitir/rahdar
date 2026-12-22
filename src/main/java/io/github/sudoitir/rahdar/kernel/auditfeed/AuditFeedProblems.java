package io.github.sudoitir.rahdar.kernel.auditfeed;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of legal holds (ADR-0260, ADR-0303). */
public final class AuditFeedProblems {

    public static final ProblemType LEGAL_HOLD_LIMIT = ProblemType.define(
            "legal-hold-limit",
            "Too many legal holds",
            "The audit trail has the most active legal holds allowed, so none was placed. Release one that is no longer needed, or cover the records with a wider hold.",
            CONFLICT);

    public static final ProblemType LEGAL_HOLD_RELEASES_DIFFER = ProblemType.define(
            "legal-hold-releases-differ",
            "An older release still runs",
            "An instance of an older release does not know legal holds and could be deleting old audit records at this moment, so the first hold was not placed. Finish the upgrade on every instance, then try again.",
            CONFLICT);

    public static final ProblemType LEGAL_HOLD_BUSY = ProblemType.define(
            "legal-hold-busy",
            "Old audit records are being deleted",
            "Retention is deleting old audit records at this moment, and a hold cannot be placed or released in between, so nothing was changed. Try again in a minute.",
            CONFLICT);

    public static final ProblemType LEGAL_HOLD_RELEASED = ProblemType.define(
            "legal-hold-released",
            "Released already",
            "The legal hold was released before, so it cannot be released again. Read the hold to see who released it and when.",
            CONFLICT);

    private AuditFeedProblems() {}
}
