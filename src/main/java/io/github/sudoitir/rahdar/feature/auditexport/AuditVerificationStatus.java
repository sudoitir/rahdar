package io.github.sudoitir.rahdar.feature.auditexport;

/** How a verification of the audit chain stands. */
public enum AuditVerificationStatus {
    RUNNING,
    /** Every entry from the first on and every audit record there is were checked, and all of it holds. */
    VERIFIED,
    /**
     * Everything that has to be there was checked and holds. Older entries or records are out of reach, only because
     * retention removed them or the chain began after them.
     */
    VERIFIED_WITHIN_RETENTION,
    /** What was checked holds, and something that has to be there could not be checked: somebody should look why. */
    INCOMPLETE,
    BROKEN,
    CANCELLED,
    /** It could not go on; that says nothing about the chain. */
    FAILED
}
