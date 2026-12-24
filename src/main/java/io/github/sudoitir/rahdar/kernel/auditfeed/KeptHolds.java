package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes the holds of a plugin legal holds of the product, with their id, author, times and release (ADR-0308). They are here
 * before the plugin ends, so nothing they cover can be deleted in between. A hold that somebody released here stays
 * released.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class KeptHolds {

    private static final int MAX_REASON = 1000;
    private static final String NO_REASON = "No reason was given.";
    private static final String UNKNOWN = "unknown";

    private final LegalHoldStore store;
    private final ScopeHierarchy clusters;

    /** @return how many were added or released */
    @Transactional(propagation = Propagation.MANDATORY)
    public int keep(String pluginId, List<AuditKeeper.Hold> holds) {
        store.lock();
        int changed = 0;
        for (AuditKeeper.Hold hold : holds) {
            Optional<LegalHold> here = store.get(hold.id());
            if (here.isEmpty()) {
                store.add(legal(hold));
                changed++;
            } else if (here.get().active() && hold.releasedAt() != null) {
                store.release(hold.id(), release(hold));
                changed++;
            }
        }
        if (changed > 0) {
            log.info("legal-hold kept from plugin={} changed={} of={}", pluginId, changed, holds.size());
        }
        return changed;
    }

    /** For a plugin that cannot say what it holds: nothing written until now is deleted until somebody releases this. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID keepEverything(String pluginId, Actor by, Instant now) {
        store.lock();
        LegalHold hold = new LegalHold(
                Ids.v7(),
                "The plugin " + pluginId + " was removed while it could not say which audit records it holds.",
                new AuditHold(null, now, null, null, null, null, null),
                null,
                by.userId(),
                by.displayName(),
                now,
                null);
        store.add(hold);
        log.warn("legal-hold placed id={}: plugin={} could not say what it holds", hold.id(), pluginId);
        return hold.id();
    }

    private LegalHold legal(AuditKeeper.Hold hold) {
        UUID cluster = hold.records().clusterId();
        return new LegalHold(
                hold.id(),
                reason(hold.reason()),
                hold.records(),
                cluster == null ? null : name(cluster),
                hold.placedById(),
                hold.placedBy() == null ? UNKNOWN : hold.placedBy(),
                hold.placedAt(),
                hold.releasedAt() == null ? null : release(hold));
    }

    private String name(UUID cluster) {
        String name = clusters.clusterName(cluster);
        return name != null
                ? name
                : store.recordedClusterName(cluster).stream().findFirst().orElse(null);
    }

    private static LegalHold.Release release(AuditKeeper.Hold hold) {
        return new LegalHold.Release(
                hold.releasedById(),
                hold.releasedBy() == null ? UNKNOWN : hold.releasedBy(),
                hold.releasedAt(),
                reason(hold.releaseReason()));
    }

    private static String reason(String given) {
        String text = given == null ? "" : given.strip();
        if (text.isEmpty()) {
            return NO_REASON;
        }
        return text.length() > MAX_REASON ? text.substring(0, MAX_REASON) : text;
    }
}
