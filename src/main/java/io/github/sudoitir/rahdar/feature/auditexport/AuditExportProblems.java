package io.github.sudoitir.rahdar.feature.auditexport;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the audit chain and its destinations (ADR-0260, ADR-0306, ADR-0307). */
public final class AuditExportProblems {

    public static final ProblemType AUDIT_CHAIN_ON = ProblemType.define(
            "audit-chain-on",
            "The audit chain is on already",
            "Audit records are being added to the chain, so there is nothing to turn on. Read the chain to see since when.",
            CONFLICT);

    public static final ProblemType AUDIT_CHAIN_OFF = ProblemType.define(
            "audit-chain-off",
            "The audit chain is off already",
            "No audit records are being added to the chain, so there is nothing to turn off.",
            CONFLICT);

    public static final ProblemType AUDIT_CHAIN_BUSY = ProblemType.define(
            "audit-chain-busy",
            "Old audit records are being deleted",
            "Retention is deleting old audit records at this moment, and the chain cannot be turned on in between, so nothing was changed. Try again in a minute.",
            CONFLICT);

    public static final ProblemType AUDIT_CHAIN_EMPTY = ProblemType.define(
            "audit-chain-empty",
            "The audit chain has no entries",
            "There is nothing to verify yet. Turn the chain on, and verify it once it has entries.",
            CONFLICT);

    public static final ProblemType AUDIT_VERIFICATION_RUNNING = ProblemType.define(
            "audit-verification-running",
            "A verification is running",
            "The audit chain is verified by one run at a time. Wait for the one that is running, or cancel it.",
            CONFLICT);

    public static final ProblemType AUDIT_VERIFICATION_ENDED = ProblemType.define(
            "audit-verification-ended",
            "The verification has ended",
            "Only a running verification can be cancelled. Read this one to see how it ended.",
            CONFLICT);

    public static final ProblemType AUDIT_CHAIN_NEEDED = ProblemType.define(
            "audit-chain-needed",
            "The audit chain is needed",
            "Audit destinations receive the entries of the chain, so it cannot be turned off while there is one. Delete the destinations first.",
            CONFLICT);

    public static final ProblemType DUPLICATE_AUDIT_DESTINATION_NAME = ProblemType.define(
            "duplicate-audit-destination-name",
            "The name is taken",
            "Another audit destination has this name. Choose another one.",
            CONFLICT);

    public static final ProblemType AUDIT_DESTINATION_LIMIT = ProblemType.define(
            "audit-destination-limit",
            "Too many audit destinations",
            "There are as many audit destinations as an installation may add. Delete one first.",
            CONFLICT);

    public static final ProblemType AUDIT_DESTINATION_RELEASES_DIFFER = ProblemType.define(
            "audit-destination-releases-differ",
            "An older release still runs",
            "A replica of a release that does not know audit destinations is still running, so none can be added. Finish the upgrade first.",
            CONFLICT);

    public static final ProblemType AUDIT_ENTRY_NOT_REFUSED = ProblemType.define(
            "audit-entry-not-refused",
            "The destination does not refuse this entry",
            "Only the entry that a destination refuses now, sent alone, can be left out. Read the destination again: it may have accepted the entry since, or be unreachable, which leaving out an entry does not help.",
            CONFLICT);

    public static final ProblemType AUDIT_DESTINATION_NOTHING_TO_RESEND = ProblemType.define(
            "audit-destination-nothing-to-resend",
            "There is nothing to send again",
            "The audit chain has no entry from that time on which the destination has received. Choose an earlier time; what it has not received yet is sent anyway.",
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

    private AuditExportProblems() {}
}
