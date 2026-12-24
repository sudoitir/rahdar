package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.HeavyTimeoutException;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.LockTimeouts;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationQueries;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Legal holds on the audit trail (ADR-0305): what one covers is not deleted until it is released. Placing a hold is never
 * held for approval, because the records could be deleted while it waited. Releasing one goes through the gate.
 *
 * <p>Why a hold was placed or released is personal data. Only holders of {@link AuditFeedPermissions#HOLD} read it here,
 * and whoever decides about a release or administers users reads it in that request. It is in no audit event and no log.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LegalHolds {

    /** As many as a plugin may name: every purge compares each old record with each hold. */
    public static final int MAX_ACTIVE = 200;

    static final String RELEASE = "legal-hold.release";

    private static final int MAX_REASON = 1000;
    private static final int MAX_FILTER = 500;
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant TOO_LATE = Instant.parse("+10000-01-01T00:00:00Z");
    private static final String TARGET_TYPE = "LEGAL_HOLD";
    private static final String MAY_HOLD =
            "@perm.can(T(io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions).HOLD)";

    /** A console asks while somebody types, so each has one. It may count twice: for the name, then for the hold. */
    private static final HeavyRequests.Endpoint PREVIEW =
            new HeavyRequests.Endpoint("legal hold previews", 1, HeldRecords.TIME.multipliedBy(4), HeldRecords.MAX);

    private final LegalHoldStore store;
    private final HoldlessReplicas older;
    private final HeldRecords records;
    private final OperationGate gate;
    private final HeldOperationQueries open;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;
    private final ScopeHierarchy clusters;
    private final HeavyRequests heavy;
    private final Clock clock;

    /**
     * How holds stand, beside a page of them.
     *
     * @param instancesWithoutHolds the live instances of a release that does not know holds
     */
    public record Standing(int active, int instancesWithoutHolds) {}

    public record HoldReleaseParams(UUID holdId, String reason) {}

    /** What a release is pinned to. */
    private record Seen(UUID holdId, boolean active) {}

    // ---- reading -------------------------------------------------------------------------------------

    /**
     * Holds, newest first.
     *
     * @param active only the active or only the released ones; null for both
     * @param after the id of the last hold of the page before
     */
    @PreAuthorize(MAY_HOLD)
    public CursorPage<LegalHold> list(Boolean active, UUID after, int size) {
        LegalHold last = after == null
                ? null
                : store.get(after)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "cursor is not one this endpoint gave; use the next of a previous page."));
        List<LegalHold> found = store.list(active, last, size + 1);
        if (found.size() <= size) {
            return CursorPage.of(found, size, null);
        }
        List<LegalHold> page = found.subList(0, size);
        return CursorPage.of(page, size, page.getLast().id().toString());
    }

    @PreAuthorize(MAY_HOLD)
    public Standing standing() {
        return new Standing(store.countActive(), older.live().size());
    }

    @PreAuthorize(MAY_HOLD)
    public LegalHold get(UUID id) {
        return require(id);
    }

    /** How many records a hold like this would cover now, and of which months. */
    @PreAuthorize(MAY_HOLD)
    public HeldRecords.ByMonth preview(AuditHold covers) {
        // Looking up how a user is spelled in the records may count too.
        return heavy.run(PREVIEW, actors.resolve().displayName(), _ -> records.byMonth(checked(covers)));
    }

    /** The releases that wait for a second person, newest first. */
    @PreAuthorize(MAY_HOLD)
    public List<HeldOperationView> pendingReleases() {
        return open.openByType(RELEASE);
    }

    /** How many records {@code hold} covers now; null when that cannot be counted, which changes nothing for the hold. */
    @PreAuthorize(MAY_HOLD)
    public HeldRecords.Count covered(LegalHold hold) {
        try {
            return count(hold.records());
        } catch (HeavyLimitException | HeavyTimeoutException | DataAccessException e) {
            log.info("legal-hold not counted id={}: {}", hold.id(), e.getClass().getSimpleName());
            return null;
        }
    }

    private HeldRecords.Count count(AuditHold covers) {
        return heavy.run(PREVIEW, actors.resolve().displayName(), _ -> records.count(List.of(covers), null));
    }

    // ---- placing -------------------------------------------------------------------------------------

    @PreAuthorize(MAY_HOLD)
    public LegalHold place(String reason, AuditHold covers) {
        String why = checked(reason);
        AuditHold asked = checked(covers);
        // Before the transaction: one that has read the audit trail and waits for the lock would keep a month from
        // being
        // dropped by whoever has the lock.
        String clusterName = clusterName(asked.clusterId());
        Actor actor = actors.resolve();
        LegalHold hold =
                new LegalHold(Ids.v7(), why, asked, clusterName, actor.userId(), actor.displayName(), now(), null);
        AuditEvent event = begin("PLACE_LEGAL_HOLD", hold);
        return changes.run(event, () -> {
            lock();
            int active = store.countActive();
            if (active >= MAX_ACTIVE) {
                throw new ConflictException(
                        AuditFeedProblems.LEGAL_HOLD_LIMIT,
                        "There are " + active + " active legal holds, and at most " + MAX_ACTIVE
                                + " are allowed. Release one first.");
            }
            if (active == 0) {
                requireNoOlderRelease();
            }
            store.add(hold);
            log.info("legal-hold placed id={} active={}", hold.id(), active + 1);
            return hold;
        });
    }

    private void lock() {
        try {
            store.lock();
        } catch (DataAccessException e) {
            if (LockTimeouts.is(e)) {
                throw new ConflictException(
                        AuditFeedProblems.LEGAL_HOLD_BUSY,
                        "Old audit records are being deleted at this moment, so nothing was changed. Try again in a"
                                + " minute.",
                        e);
            }
            throw e;
        }
    }

    /** With a hold in place the database stops an older release; until then it could be dropping a month. */
    private void requireNoOlderRelease() {
        List<Replica> live = older.live();
        if (!live.isEmpty()) {
            String releases = live.stream()
                    .map(replica -> replica.version() + " on " + replica.host())
                    .distinct()
                    .sorted()
                    .collect(Collectors.joining(", "));
            throw new ConflictException(
                    AuditFeedProblems.LEGAL_HOLD_RELEASES_DIFFER,
                    "An older release still runs (" + releases + ") and could be deleting records this hold covers."
                            + " Finish the upgrade first.");
        }
    }

    // ---- releasing -----------------------------------------------------------------------------------

    @PreAuthorize(MAY_HOLD)
    public LegalHold release(UUID id, String reason) {
        return gatedRelease(planRelease(id, reason));
    }

    /** What {@link #release} would do. */
    @PreAuthorize(MAY_HOLD)
    public HoldReleaseParams planRelease(UUID id, String reason) {
        String why = checked(reason);
        if (id == null) {
            throw new IllegalArgumentException("A release needs the id of the hold.");
        }
        if (!require(id).active()) {
            throw released();
        }
        return new HoldReleaseParams(id, why);
    }

    @PreAuthorize(MAY_HOLD)
    public String stateNow(HoldReleaseParams p) {
        return SeenState.key(store.get(p.holdId())
                .map(hold -> new Seen(hold.id(), hold.active()))
                .orElse(null));
    }

    /** Runs an approved release as its requester. */
    @PreAuthorize(MAY_HOLD)
    public void replay(HoldReleaseParams p) {
        gatedRelease(p);
    }

    @Gated(RELEASE)
    private LegalHold gatedRelease(HoldReleaseParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("RELEASE_LEGAL_HOLD", require(p.holdId()));
            return changes.run(event, () -> {
                // Whoever places a hold counts the active ones to know whether an older release is kept out already.
                lock();
                Actor actor = actors.resolve();
                if (!store.release(
                        p.holdId(), new LegalHold.Release(actor.userId(), actor.displayName(), now(), p.reason()))) {
                    throw released();
                }
                log.info("legal-hold released id={}", p.holdId());
                return require(p.holdId());
            });
        });
    }

    // ---- what has to hold ----------------------------------------------------------------------------

    private LegalHold require(UUID id) {
        return store.get(id).orElseThrow(() -> new NotFoundException("Legal hold", id));
    }

    private static ConflictException released() {
        return new ConflictException(AuditFeedProblems.LEGAL_HOLD_RELEASED, "This legal hold was released already.");
    }

    /** As the database keeps it, so that what is returned is what is stored. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String checked(String reason) {
        String text = reason == null ? "" : reason.strip();
        if (text.isEmpty() || text.length() > MAX_REASON || text.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("reason must be 1 to " + MAX_REASON + " characters.");
        }
        return text;
    }

    private AuditHold checked(AuditHold covers) {
        AuditHold asked = new AuditHold(
                time("from", covers.from()),
                time("to", covers.to()),
                covers.clusterId(),
                username(filter("username", covers.username())),
                filter("action", covers.action()),
                filter("targetType", covers.targetType()),
                exact("targetName", covers.targetName()));
        boolean coversEverything = Stream.of(
                        asked.from(),
                        asked.to(),
                        asked.clusterId(),
                        asked.username(),
                        asked.action(),
                        asked.targetType(),
                        asked.targetName())
                .noneMatch(field -> field != null);
        if (coversEverything) {
            throw new IllegalArgumentException("A legal hold needs a time range or at least one filter.");
        }
        if (asked.from() != null && asked.to() != null && asked.from().isAfter(asked.to())) {
            throw new IllegalArgumentException("from must not be after to.");
        }
        return asked;
    }

    /**
     * As typed when records have it that way, because an account may have been spelled differently before. Otherwise as the
     * account is spelled. Someone without an account is taken as typed.
     */
    private String username(String typed) {
        if (typed == null) {
            return null;
        }
        String account = store.accountName(typed).orElse(typed);
        return account.equals(typed) || records.anyOf(typed) ? typed : account;
    }

    /** Outside of these years the database does not read a time as it was written. */
    private static Instant time(String name, Instant at) {
        if (at != null && (at.isBefore(EARLIEST) || !at.isBefore(TOO_LATE))) {
            throw new IllegalArgumentException(name + " must be in the years 1 to 9999.");
        }
        return at;
    }

    private static String filter(String name, String value) {
        return value == null ? null : exact(name, value.strip());
    }

    /** Spaces are kept: the name of a queue may begin or end with one. */
    private static String exact(String name, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.length() > MAX_FILTER || text.indexOf('\0') >= 0) {
            throw new IllegalArgumentException(name + " must be at most " + MAX_FILTER + " characters.");
        }
        return text;
    }

    /** A cluster that was removed can still be held by its records; an id nobody knows would protect nothing unnoticed. */
    private String clusterName(UUID clusterId) {
        if (clusterId == null) {
            return null;
        }
        String name = clusters.clusterName(clusterId);
        if (name != null) {
            return name;
        }
        List<String> recorded = store.recordedClusterName(clusterId);
        if (recorded.isEmpty()) {
            throw new IllegalArgumentException("clusterId names no cluster, and no audit record has it.");
        }
        return recorded.getFirst();
    }

    /**
     * An event of the installation, also for a hold on one cluster, because whoever reads the cluster would see that its
     * records are held. It says that there is a reason to look up, not which.
     */
    private AuditEvent begin(String action, LegalHold hold) {
        AuditHold covers = hold.records();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", covers.from() == null ? null : covers.from().toString());
        params.put("to", covers.to() == null ? null : covers.to().toString());
        params.put(
                "cluster",
                covers.clusterId() == null ? null : covers.clusterId().toString());
        params.put("username", covers.username());
        params.put("action", covers.action());
        params.put("targetType", covers.targetType());
        params.put("targetName", covers.targetName());
        params.values().removeIf(value -> value == null);
        return audit.begin(actors.resolve(), action, TARGET_TYPE, hold.id().toString(), null, null, params, false);
    }
}
