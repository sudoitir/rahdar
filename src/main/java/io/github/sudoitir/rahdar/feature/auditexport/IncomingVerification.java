package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Removals;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Stage;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifference;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifferences;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Verifies what was copied of a plugin's chain as the chain in use is verified, against the audit trail too, before it takes
 * the place of that (ADR-0308). What does not hold is no reason to refuse, because it can be evidence, but whoever switches
 * has to know it.
 *
 * <p>The first run reads everything. Each one after it reads the entries that were copied since and compares the records from the
 * lowest id on that got an entry or a place in the trail since, so that little is left when the plugin stands still.
 */
@Component
@RequiredArgsConstructor
class IncomingVerification {

    private final AuditHandOvers handOvers;
    private final IncomingChain incoming;
    private final Verifier verifier;

    /** One page more, or the beginning of a run; false when all that was copied is verified or the hand-over is over. */
    boolean step(String pluginId) {
        HandOver now = handOvers.find(pluginId).filter(h -> !h.done()).orElse(null);
        if (now == null || through(now) == now.copiedSeq()) {
            return false;
        }
        VerificationProgress before = progress(now);
        VerificationProgress next = before == null || before.stage() == Stage.DONE
                ? begin(now, before)
                : verifier.of(incoming.reading(now)).step(before, List.of());
        // When another replica was faster, its page counts.
        handOvers.verified(now, VerificationStore.JSON.writeValueAsString(next));
        return true;
    }

    private VerificationProgress begin(HandOver now, VerificationProgress before) {
        VerificationProgress fresh = verifier.of(incoming.reading(now)).begin();
        if (before == null) {
            // The record of the switch will say from when on the chain has records.
            return fresh.toBuilder()
                    .removals(new Removals(null, incoming.recordsFrom(now).orElse(null)))
                    .build();
        }
        AuditPosition after = before.newest();
        return fresh.toBuilder()
                .checkedTo(before.headSeq())
                .checkedHash(before.headHash())
                .youngest(before.youngest())
                .removals(before.removals())
                .findings(before.findings())
                .finding(before.finding())
                .kinds(before.kinds())
                .knownTo(before.headSeq())
                .knownPlace(before.newest())
                .fromEventId(incoming.lowestIdSince(before.headSeq(), after, fresh.newest())
                        .orElse(Long.MAX_VALUE))
                .build();
    }

    /** Up to which entry it is known what does not hold; the one before the first when nothing is. */
    static long through(HandOver handOver) {
        VerificationProgress p = progress(handOver);
        if (p == null) {
            return handOver.firstSeq() - 1;
        }
        return p.stage() == Stage.DONE ? p.headSeq() : Math.max(p.knownTo(), handOver.firstSeq() - 1);
    }

    static Optional<AuditChainDifferences> differences(HandOver handOver) {
        return Optional.ofNullable(progress(handOver))
                .filter(p -> p.finding() != null)
                .map(p -> new AuditChainDifferences(
                        p.findings(),
                        p.finding().seq(),
                        p.finding().text(),
                        p.kinds().stream()
                                .map(f -> new AuditChainDifference(f.code().name(), f.text()))
                                .toList()));
    }

    private static VerificationProgress progress(HandOver handOver) {
        return handOver.verification() == null
                ? null
                : VerificationStore.JSON.readValue(handOver.verification(), VerificationProgress.class);
    }
}
