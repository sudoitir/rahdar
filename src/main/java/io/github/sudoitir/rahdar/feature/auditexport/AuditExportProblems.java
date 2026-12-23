package io.github.sudoitir.rahdar.feature.auditexport;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the audit chain (ADR-0260, ADR-0306). */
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

    private AuditExportProblems() {}
}
