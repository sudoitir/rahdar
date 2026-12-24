package io.github.sudoitir.rahdar.feature.auditexport;

/** What an entry of the audit chain says. */
public enum AuditChainEntryKind {
    /** An audit record. One that got its outcome later is there twice. */
    EVENT,
    /** Records were lost before they were chained. */
    GAP,
    /** The number and hash of the entry before it. */
    ANCHOR
}
