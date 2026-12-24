package io.github.sudoitir.rahdar.kernel.auditfeed;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of legal holds and of plugins that keep the audit trail (ADR-0260, ADR-0305, ADR-0308). */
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

    public static final ProblemType AUDIT_HAND_OVER_REFUSED = ProblemType.define(
            "audit-hand-over-refused",
            "The audit records cannot be handed over now",
            "Something is in the way of going on with the audit records of the plugin; the detail says what. Nothing was changed and the plugin goes on. Read the hand-over again for everything that is in the way.",
            CONFLICT);

    public static final ProblemType AUDIT_HAND_OVER_UNCONFIRMED = ProblemType.define(
            "audit-hand-over-unconfirmed",
            "What follows for the audit records is not accepted",
            "Stopping the plugin moves or ends its audit chain and its destinations. Read what follows, then send acceptAudit=true. After a hand-over there is no way back except a database backup from before.",
            CONFLICT);

    public static final ProblemType AUDIT_HANDED_OVER = ProblemType.define(
            "audit-handed-over",
            "The plugin handed its audit records over",
            "The audit chain of the plugin goes on without it, and a second chain would give out the same numbers, so the plugin cannot be started again. Purge its data first; it then starts with nothing.",
            CONFLICT);

    private AuditFeedProblems() {}
}
