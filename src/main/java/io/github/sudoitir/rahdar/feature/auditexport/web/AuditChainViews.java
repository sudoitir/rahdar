package io.github.sudoitir.rahdar.feature.auditexport.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.auditexport.AuditChain.Overview;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChainEntryKind;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChainFindingCode;
import io.github.sudoitir.rahdar.feature.auditexport.AuditVerificationStatus;
import io.github.sudoitir.rahdar.feature.auditexport.ChainEntry;
import io.github.sudoitir.rahdar.feature.auditexport.ChainHead;
import io.github.sudoitir.rahdar.feature.auditexport.ChainState;
import io.github.sudoitir.rahdar.feature.auditexport.Verification;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Standing;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The wire shapes of the audit chain API. */
public final class AuditChainViews {

    private AuditChainViews() {}

    public record AuditChainView(
            @Schema(requiredMode = REQUIRED, description = "Whether audit records are being added.")
            boolean running,

            @Schema(nullable = true, description = "When it was last turned on or off.")
            Instant switchedAt,

            @Schema(nullable = true) String switchedBy,

            @Schema(requiredMode = REQUIRED, description = "The number of the newest entry; 0 when there is none.")
            long headEntry,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "The hash of the newest entry. Keep it with its number outside this installation: only a"
                                    + " head from outside shows that the whole chain was written anew.")
            String headHash,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The oldest entry still held; retention removed those before it.")
            long firstEntry,

            @Schema(nullable = true, description = "When retention last removed entries.")
            Instant purgedAt,

            @Schema(
                    nullable = true,
                    description = "When the oldest audit record that is not chained yet was written; null when there is"
                            + " none, and while the chain is off.")
            Instant waitingSince,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How often in a row adding records failed. It is tried again by itself.")
            int failures) {

        static AuditChainView of(Overview overview) {
            ChainState state = overview.state();
            return new AuditChainView(
                    state.running(),
                    state.switchedAt(),
                    state.switchedBy(),
                    state.headSeq(),
                    state.headHash(),
                    state.firstSeq(),
                    state.purgedAt(),
                    overview.standing().map(Standing::waitingSince).orElse(null),
                    overview.standing().map(Standing::failures).orElse(0));
        }
    }

    public record AuditChainEntryView(
            @Schema(requiredMode = REQUIRED) long entry,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "EVENT is an audit record, GAP says that records were lost before they were chained, and"
                                    + " ANCHOR repeats the entry before it.")
            AuditChainEntryKind kind,

            @Schema(nullable = true, description = "The id of the audit record of an EVENT.")
            Long auditEventId,

            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(requiredMode = REQUIRED) String hash,
            @Schema(requiredMode = REQUIRED) String previousHash) {

        static AuditChainEntryView of(ChainEntry e) {
            return new AuditChainEntryView(e.seq(), e.kind(), e.eventId(), e.ts(), e.hash(), e.prevHash());
        }
    }

    public record AuditChainHead(
            @Schema(requiredMode = REQUIRED, description = "The number of an entry, from 1 on.")
            Long entry,

            @Schema(requiredMode = REQUIRED, description = "Its hash, 64 lower-case hex digits.")
            String hash) {}

    public record AuditChainVerificationRequest(
            @Schema(
                    nullable = true,
                    description = "Entries kept outside this installation to compare the chain with, up to 1000.")
            List<AuditChainHead> heads) {

        List<ChainHead> toHeads() {
            return heads == null
                    ? List.of()
                    : heads.stream()
                            .map(h -> h == null || h.entry() == null ? null : new ChainHead(h.entry(), h.hash()))
                            .toList();
        }
    }

    public record AuditChainVerificationView(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "VERIFIED: everything there is was checked and holds. VERIFIED_WITHIN_RETENTION: the same for"
                                    + " everything that has to be there; older entries or records are out of reach because of"
                                    + " retention or because the chain began later. INCOMPLETE: what was checked holds, but"
                                    + " something that has to be there could not be checked, such as lost or unchained records."
                                    + " BROKEN: something does not hold. FAILED: the run could not go on, which says nothing"
                                    + " about the chain. Without a head from outside, this does not show that the newest"
                                    + " entries were removed with their records, or that the whole chain was written anew.")
            AuditVerificationStatus status,

            @Schema(requiredMode = REQUIRED) String requestedBy,
            @Schema(requiredMode = REQUIRED) Instant requestedAt,
            @Schema(nullable = true) Instant finishedAt,
            @Schema(requiredMode = REQUIRED) CheckedEntriesView entries,
            @Schema(requiredMode = REQUIRED) CheckedRecordsView records,
            @Schema(requiredMode = REQUIRED) CheckedHeadsView heads,

            @Schema(requiredMode = REQUIRED, description = "How many things do not hold.")
            long findings,

            @Schema(nullable = true, description = "The one with the lowest entry.")
            AuditChainFindingView finding) {

        static AuditChainVerificationView of(Verification v) {
            VerificationProgress p = v.progress();
            return new AuditChainVerificationView(
                    v.id(),
                    v.status(),
                    v.requestedBy(),
                    v.requestedAt(),
                    v.finishedAt(),
                    new CheckedEntriesView(
                            p.entries(),
                            p.entries() == 0 ? null : p.firstSeq(),
                            p.entries() == 0 ? null : p.checkedTo(),
                            p.headSeq(),
                            p.firstSeq() - 1,
                            p.gaps(),
                            p.lost(),
                            p.uncountedGaps()),
                    new CheckedRecordsView(
                            p.trailCompared(),
                            p.records(),
                            p.recordsFrom(),
                            p.recordsTo(),
                            p.removed(),
                            p.withoutEntry(),
                            p.later(),
                            p.overdue(),
                            p.notProvable()),
                    new CheckedHeadsView(v.heads().size(), p.headsMatched(), p.headsTooOld()),
                    p.findings(),
                    p.finding() == null
                            ? null
                            : new AuditChainFindingView(
                                    p.finding().code(),
                                    p.finding().seq(),
                                    p.finding().eventId(),
                                    p.finding().text()));
        }
    }

    @Schema(description = "The entries whose links and hashes were checked.")
    public record CheckedEntriesView(
            @Schema(requiredMode = REQUIRED) long checked,
            @Schema(nullable = true) Long from,
            @Schema(nullable = true) Long to,

            @Schema(requiredMode = REQUIRED, description = "The newest entry when the verification was asked for.")
            long head,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many older entries retention removed, which cannot be checked.")
            long removedByRetention,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many entries say that records were lost before they were chained.")
            long gaps,

            @Schema(requiredMode = REQUIRED, description = "How many records those say were lost.")
            long lostRecords,

            @Schema(requiredMode = REQUIRED, description = "How many of the gaps do not know how many were lost.")
            long gapsWithoutCount) {}

    @Schema(description = "The audit records that were compared with their entries.")
    public record CheckedRecordsView(
            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether the whole audit trail was compared. It is not when the chain itself is broken.")
            boolean complete,

            @Schema(requiredMode = REQUIRED) long checked,

            @Schema(nullable = true, description = "When the oldest of them was written.")
            Instant from,

            @Schema(nullable = true, description = "When the newest of them was written.")
            Instant to,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Records that have an entry and that retention removed from the audit trail, so they could"
                                    + " not be compared.")
            long removedByRetention,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Records in the audit trail that have no entry because retention removed it or the chain"
                                    + " began after them, so they could not be compared.")
            long withoutEntry,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Records that were written or got their outcome since the verification was asked for, or"
                                    + " shortly before.")
            long later,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Records that should have an entry and have none, because they were written ten minutes or"
                                    + " more before the verification was asked for. The chain is behind, or off.")
            long notChained,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Records whose oldest entry was added more than seven days after they were written. An older"
                                    + " entry may have been removed by retention, so nobody can say whether they were changed"
                                    + " before that. A record that got its outcome so late is one of them too. So is a"
                                    + " record or an entry that is gone because of a purge that is not chained yet: verify"
                                    + " again when it is.")
            long notProvable) {}

    @Schema(description = "The heads from outside this installation.")
    public record CheckedHeadsView(
            @Schema(requiredMode = REQUIRED) int given,
            @Schema(requiredMode = REQUIRED) int matched,

            @Schema(requiredMode = REQUIRED, description = "Older than the oldest entry, so not compared.")
            int tooOld) {}

    public record AuditChainFindingView(
            @Schema(requiredMode = REQUIRED) AuditChainFindingCode code,
            @Schema(requiredMode = REQUIRED) long entry,
            @Schema(nullable = true) Long auditEventId,
            @Schema(requiredMode = REQUIRED) String text) {}
}
