package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * released, and one that covers other records in the plugin by now is kept both as it was and as it is.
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
        List<LegalHold> active = store.listActive();
        int changed = 0;
        for (AuditKeeper.Hold hold : holds) {
            LegalHold given = legal(hold, hold.id());
            Optional<LegalHold> here = store.get(hold.id());
            if (here.isEmpty()) {
                store.add(given);
                changed++;
            } else if (hold.releasedAt() != null) {
                changed += release(hold, active);
            } else if (!here.get().records().equals(given.records())) {
                changed += addBeside(legal(hold, beside(hold.id(), given.records())));
            }
        }
        if (changed > 0) {
            log.info("legal-hold kept from plugin={} changed={} of={}", pluginId, changed, holds.size());
        }
        return changed;
    }

    /** It covers something else than when it was kept. The hold that is here is never narrowed; another one covers the rest. */
    private int addBeside(LegalHold now) {
        if (store.get(now.id()).isPresent()) {
            return 0;
        }
        store.add(now);
        return 1;
    }

    /** With the ones that were added beside it. */
    private int release(AuditKeeper.Hold hold, List<LegalHold> active) {
        int released = 0;
        for (LegalHold here : active) {
            if (here.id().equals(hold.id()) || here.id().equals(beside(hold.id(), here.records()))) {
                store.release(here.id(), release(hold));
                released++;
            }
        }
        return released;
    }

    /** The same id for the same records every time, so that it is added once and is known again. */
    private static UUID beside(UUID id, AuditHold records) {
        return UUID.nameUUIDFromBytes((id + " " + records).getBytes(StandardCharsets.UTF_8));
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

    private LegalHold legal(AuditKeeper.Hold hold, UUID id) {
        AuditHold given = hold.records();
        UUID cluster = given.clusterId();
        AuditHold records = new AuditHold(
                stored(given.from()),
                stored(given.to()),
                cluster,
                given.username(),
                given.action(),
                given.targetType(),
                given.targetName());
        return new LegalHold(
                id,
                reason(hold.reason()),
                records,
                cluster == null ? null : name(cluster),
                hold.placedById(),
                hold.placedBy() == null ? UNKNOWN : hold.placedBy(),
                hold.placedAt(),
                hold.releasedAt() == null ? null : release(hold));
    }

    /** As the database keeps it, so that it is equal when it is read again. */
    private static Instant stored(Instant at) {
        return at == null ? null : at.truncatedTo(ChronoUnit.MICROS);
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
