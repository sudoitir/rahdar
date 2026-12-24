package io.github.sudoitir.rahdar.feature.auditexport;

/** What does not hold. */
public enum AuditChainFindingCode {
    ENTRY_MISSING("Entry %1$d is missing."),
    LINK_BROKEN("Entry %1$d does not follow the entry before it."),
    ENTRY_CHANGED("Entry %1$d was changed: its content does not match its hash."),
    NEWEST_MISSING("The newest entries are missing, from entry %1$d on."),
    HEAD_CHANGED("The newest entry, %1$d, is not the one that was recorded as the newest."),
    RECORD_CHANGED("Audit record %2$d is not what entry %1$d says it was."),
    RECORD_REWRITTEN(
            "Audit record %2$d was changed after it had its outcome: entry %1$d says something else than before."),
    RECORD_DELETED("Audit record %2$d of entry %1$d was deleted, and retention did not do it."),
    RECORD_NOT_CHAINED("Audit record %2$d was never chained, though later ones were. It would be before entry %1$d."),
    RECORD_OUT_OF_REACH("Audit record %2$d is at a place in the audit trail that no record can have, where it is never"
            + " chained. It was found at entry %1$d."),
    RECORD_REPEATED("There is more than one audit record with the id %2$d. It was found at entry %1$d."),
    ENTRY_REMOVED("The entry of audit record %2$d was removed from before entry %1$d, and retention did not do it."),
    HEAD_DIFFERS("Entry %1$d has another hash than the head that was given: the chain was written anew."),
    HEAD_BEYOND("The head that was given is entry %1$d, and the chain ends before it.");

    private final String text;

    AuditChainFindingCode(String text) {
        this.text = text;
    }

    String text(long entry, Long auditEventId) {
        return text.formatted(entry, auditEventId);
    }
}
