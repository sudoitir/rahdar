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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes the holds of a plugin legal holds of the product, with their id, author, times and release (ADR-0308). They are here
 * before the plugin ends, so nothing they cover can be deleted in between. A hold that somebody released here stays
 * released, one that covers nothing is left out, and one that covers other records in the plugin by now is kept both as it was and as it is.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class KeptHolds {

    private static final int MAX_REASON = 1000;
    private static final String NO_REASON = "No reason was given.";
    private static final String UNKNOWN = "unknown";

    private static final Instant BEFORE_ANY_RECORD = Instant.EPOCH;
    private static final Instant AFTER_ANY_RECORD = Instant.parse("9999-01-01T00:00:00Z");

    private final LegalHoldStore store;
    private final ScopeHierarchy clusters;

    private void lock() {
        Standstill.waitingFor("the legal holds, most likely retention that is deleting audit records", store::lock);
    }

    /**
     * Why it cannot be a legal hold here, for whoever looks before the switch; empty when it can. {@link #keep} passes over
     * such a hold, so that the others are kept, and the switch is refused while there is one.
     */
    static Optional<String> refusal(AuditKeeper.Hold hold) {
        String why = null;
        if (hold.id() == null) {
            why = "it has no id";
        } else if (hold.records() == null) {
            why = "it does not say which records it covers";
        } else if (hold.placedAt() == null) {
            why = "it does not say when it was placed";
        } else if (!isTime(hold.placedAt()) || hold.releasedAt() != null && !isTime(hold.releasedAt())) {
            why = "it was placed or released at a time that no calendar has";
        } else if (Stream.of(
                        hold.reason(),
                        hold.placedBy(),
                        hold.releasedBy(),
                        hold.releaseReason(),
                        hold.records().username(),
                        hold.records().action(),
                        hold.records().targetType(),
                        hold.records().targetName())
                .anyMatch(text -> text != null && text.indexOf('\0') >= 0)) {
            why = "a text of it has a character that the database cannot store";
        }
        return Optional.ofNullable(why)
                .map(reason -> "The hold " + hold.id() + " cannot be kept: " + reason + ". Correct it in the plugin.");
    }

    private static boolean isTime(Instant at) {
        return !at.isBefore(BEFORE_ANY_RECORD) && at.isBefore(AFTER_ANY_RECORD);
    }

    /** It ends before it begins, or before there was any record. */
    static boolean selectsNothing(AuditKeeper.Hold hold) {
        Instant from = hold.records().from();
        Instant to = hold.records().to();
        return to != null && (to.isBefore(BEFORE_ANY_RECORD) || from != null && from.isAfter(to));
    }

    /** What is said of the ones that are left out. */
    static List<String> leftOut(List<AuditKeeper.Hold> holds) {
        return holds.stream()
                .filter(hold -> refusal(hold).isEmpty() && selectsNothing(hold))
                .map(hold -> "The hold " + hold.id() + ", which ends before it begins and covers nothing")
                .toList();
    }

    /** Whether it is an active legal hold here afterwards. */
    static boolean stays(AuditKeeper.Hold hold) {
        return hold.releasedAt() == null && refusal(hold).isEmpty() && !selectsNothing(hold);
    }

    /** @return how many were added or released */
    @Transactional(propagation = Propagation.MANDATORY)
    public int keep(String pluginId, List<AuditKeeper.Hold> holds) {
        lock();
        List<LegalHold> active = store.listActive();
        int changed = 0;
        for (AuditKeeper.Hold hold : holds) {
            if (refusal(hold).isPresent()) {
                continue;
            }
            Optional<LegalHold> here = store.get(hold.id());
            if (here.isPresent() && hold.releasedAt() != null) {
                changed += release(hold, active);
                continue;
            }
            if (selectsNothing(hold)) {
                continue;
            }
            LegalHold given = legal(hold, hold.id());
            if (here.isEmpty()) {
                store.add(given);
                changed++;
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
        lock();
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
        AuditHold records = stored(given);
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

    /** As the database keeps it, so that it is equal when it is read again. It never covers less than the plugin says. */
    private static AuditHold stored(AuditHold given) {
        Instant from =
                given.from() == null || given.from().isAfter(BEFORE_ANY_RECORD) ? given.from() : BEFORE_ANY_RECORD;
        Instant to = given.to() == null || given.to().isBefore(AFTER_ANY_RECORD) ? given.to() : null;
        boolean unlimited = Stream.of(
                        from,
                        to,
                        given.clusterId(),
                        given.username(),
                        given.action(),
                        given.targetType(),
                        given.targetName())
                .allMatch(Objects::isNull);
        return new AuditHold(
                // A legal hold has to name something. An end instead would leave out what is written later.
                unlimited ? BEFORE_ANY_RECORD : micros(from),
                micros(to),
                given.clusterId(),
                given.username(),
                given.action(),
                given.targetType(),
                given.targetName());
    }

    private static Instant micros(Instant at) {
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
