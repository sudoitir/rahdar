package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Chain;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Destination;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Hold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Keeping;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Stopped;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditKeepers;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeeperUnavailableException;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeptHolds;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.RolePermissionCopies;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The moment the product goes on with what a plugin kept (ADR-0308). The plugin stands still in a transaction of its own while
 * the last entries are copied and the product takes over in the transaction that disables the plugin. When that commits, both
 * have changed; when it does not, the plugin goes on as before.
 *
 * <p>The two transactions wait for each other in no direction: this one never touches the plugin's tables, and the plugin
 * takes no lock of the product. Both have a time limit, and this one gives up well before the plugin's ends.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class KeeperSwitch implements AuditSwitch {

    /** The plugin may stand still for this long; its own transaction ends then. */
    static final Duration STANDSTILL = Duration.ofSeconds(60);

    /** Nothing is committed later than this after the plugin was asked to stop. */
    static final Duration COMMIT_BY = Duration.ofSeconds(40);

    /** Copying the last part takes at most this long. */
    private static final Duration LAST_PART = Duration.ofSeconds(15);

    /** How long to catch up before the plugin has to stop. */
    private static final Duration CATCH_UP = Duration.ofSeconds(10);

    private static final String BECAUSE = "audit hand-over";

    private static final Taking NOTHING = new Taking() {
        @Override
        public void takeOver(String pluginId) {
            // It is not about the audit trail.
        }

        @Override
        public void close() {
            // Nothing was stopped.
        }
    };

    private final KeeperOutlooks outlooks;
    private final HandOverCopy copy;
    private final AuditHandOvers handOvers;
    private final AuditKeepers keepers;
    private final KeptHolds holds;
    private final IncomingChain incoming;
    private final ChainStore chain;
    private final DestinationStore destinations;
    private final AuditFollowers followers;
    private final ApproverHeadcount access;
    private final RolePermissionCopies roles;
    private final PolicyOperationTypes policies;
    private final AuditService audit;
    private final ActorResolver actors;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Override
    public Optional<AuditOutlook> outlook(Set<String> leaving, boolean uninstall) {
        // Plugins that depend on the one that is uninstalled are only disabled.
        String asked = leaving.stream().findFirst().orElse(null);
        List<AuditOutlook> found = leaving.stream()
                .flatMap(id -> outlooks.whenStopped(id, uninstall && id.equals(asked)).stream())
                .toList();
        if (found.size() < 2) {
            return found.stream().findFirst();
        }
        List<AuditOutlook> lasting =
                found.stream().filter(AuditOutlook::needsConfirmation).toList();
        if (lasting.size() < 2) {
            return lasting.isEmpty()
                    ? found.stream().findFirst()
                    : lasting.stream().findFirst();
        }
        return Optional.of(KeeperOutlooks.withObstacles(
                lasting.getFirst(),
                List.of(new AuditObstacle(
                        "several-plugins",
                        "Several of these plugins keep audit records. Stop one after the other: "
                                + lasting.stream().map(AuditOutlook::pluginId).collect(Collectors.joining(", "))))));
    }

    @Override
    public String follows(Set<String> leaving, boolean uninstall) {
        return outlook(leaving, uninstall).map(AuditOutlook::follows).orElse(null);
    }

    @Override
    public void requireReady(Set<String> leaving, boolean uninstall, boolean accepted, String seen) {
        ready(leaving, uninstall, accepted, seen);
    }

    private Optional<AuditOutlook> ready(Set<String> leaving, boolean uninstall, boolean accepted, String seen) {
        Optional<AuditOutlook> now = outlook(leaving, uninstall);
        if (seen != null && !seen.equals(now.map(AuditOutlook::follows).orElse(null))) {
            throw new StalePreviewException("What follows for the audit trail when the plugin stops was changed in the"
                    + " meantime, so it was not stopped. Look at it again.");
        }
        now.ifPresent(outlook -> {
            requireNothingInTheWay(outlook);
            if (outlook.needsConfirmation() && !accepted) {
                throw new ConflictException(
                        AuditExportProblems.AUDIT_HAND_OVER_UNCONFIRMED,
                        "Stopping the plugin \"" + outlook.pluginId() + "\" "
                                + (outlook.effect() == AuditEffect.SWITCH
                                        ? "moves its audit records, and it cannot be enabled again."
                                        : "ends its audit chain and its destinations. Its holds are kept.")
                                + " Send acceptAudit=true to accept that.");
            }
        });
        return now;
    }

    private static void requireNothingInTheWay(AuditOutlook outlook) {
        if (!outlook.obstacles().isEmpty()) {
            throw refused(
                    outlook.obstacles().stream().map(AuditObstacle::message).collect(Collectors.joining(" ")));
        }
    }

    private static ConflictException refused(String why) {
        return new ConflictException(AuditExportProblems.AUDIT_HAND_OVER_REFUSED, why);
    }

    // ---- the switch ----------------------------------------------------------------------------------

    @Override
    public Taking begin(Set<String> leaving, boolean uninstall, boolean accepted, String seen) {
        AuditOutlook outlook = ready(leaving, uninstall, accepted, seen)
                .filter(AuditOutlook::needsConfirmation)
                .orElse(null);
        if (outlook == null) {
            return NOTHING;
        }
        return switch (outlook.effect()) {
            case PAUSE -> NOTHING;
            case KEEP_HOLDS -> keepingHolds(outlook);
            case SWITCH -> switching(outlook);
        };
    }

    private Taking keepingHolds(AuditOutlook outlook) {
        String pluginId = outlook.pluginId();
        AuditEvent event = begin("KEEP_PLUGIN_AUDIT_HOLDS", "PLUGIN", pluginId, Map.of("known", outlook.running()));
        if (!outlook.running()) {
            return new Run(
                    pluginId,
                    event,
                    null,
                    Instant.MAX,
                    () -> {
                        holds.keepEverything(pluginId, actors.resolve(), now());
                        giveUp(pluginId);
                    },
                    () -> {});
        }
        Instant asked = clock.instant();
        Stopped stopped = stop(pluginId, event);
        try {
            List<Hold> last = keepers.askStopped(pluginId, stopped, "holds", Stopped::holds);
            return new Run(
                    pluginId,
                    event,
                    stopped,
                    asked.plus(COMMIT_BY),
                    () -> {
                        holds.keep(pluginId, last);
                        giveUp(pluginId);
                    },
                    () -> {});
        } catch (RuntimeException e) {
            throw failed(pluginId, stopped, event, e);
        }
    }

    private void giveUp(String pluginId) {
        if (handOvers.lock(pluginId).isPresent()) {
            handOvers.delete(pluginId);
            incoming.clear();
        }
    }

    private Taking switching(AuditOutlook outlook) {
        String pluginId = outlook.pluginId();
        catchUp(pluginId);
        AuditEvent event = begin(AuditChain.START, AuditChain.TARGET_TYPE, AuditChain.TARGET, origin(outlook));
        Instant asked = clock.instant();
        Stopped stopped = stop(pluginId, event);
        try {
            Chain last = keepers.askStopped(pluginId, stopped, "chain", Stopped::chain);
            copyLastPart(pluginId, last);
            List<Hold> lastHolds = keepers.askStopped(pluginId, stopped, "holds", Stopped::holds);
            List<Arriving> arriving = arriving(pluginId, stopped);
            Keeping keeping = keepers.ask(pluginId, "chain", AuditKeeper::keeping);
            AtomicReference<ChainHead> replaced = new AtomicReference<>();
            return new Run(
                    pluginId,
                    event,
                    stopped,
                    asked.plus(COMMIT_BY),
                    () -> takeOver(pluginId, last, lastHolds, arriving, keeping, replaced),
                    () -> recordReplaced(replaced.get(), last));
        } catch (RuntimeException e) {
            throw failed(pluginId, stopped, event, e);
        }
    }

    private Stopped stop(String pluginId, AuditEvent event) {
        try {
            return keepers.stop(pluginId, STANDSTILL);
        } catch (KeeperUnavailableException e) {
            audit.fail(event, e.getMessage());
            throw refused(e.getMessage());
        }
    }

    private RuntimeException failed(String pluginId, Stopped stopped, AuditEvent event, RuntimeException e) {
        keepers.close(pluginId, stopped);
        // Anything else can quote what the plugin said.
        boolean worded = e instanceof ConflictException
                || e instanceof KeeperUnavailableException
                || e instanceof HandOverCopy.BrokenChainException;
        audit.fail(event, worded ? e.getMessage() : e.getClass().getSimpleName());
        return worded && !(e instanceof ConflictException) ? refused(e.getMessage()) : e;
    }

    /** What the trail says about where the chain begins, which its verification looks for (ADR-0306). */
    private Map<String, Object> origin(AuditOutlook outlook) {
        HandOver handOver = handOvers.find(outlook.pluginId()).orElseThrow();
        Map<String, Object> params = new LinkedHashMap<>();
        if (handOver.firstSeq() > 1 || !handOver.purged().equals(AuditPosition.START)) {
            incoming.beginning().ifPresent(at -> params.put(AuditChain.RECORDS_FROM, at.toString()));
        }
        params.put("plugin", outlook.pluginId());
        params.put("firstEntry", handOver.firstSeq());
        params.put("copiedTo", handOver.copiedSeq());
        params.put("copiedToHash", handOver.copiedHash());
        if (outlook.replaces() != null) {
            params.put("replacedEntry", outlook.replaces().entry());
            params.put("replacedHash", outlook.replaces().hash());
        }
        params.put(
                "destinations",
                outlook.destinations().stream()
                        .map(d -> d.name() + (d.paused() ? " (paused)" : ""))
                        .toList());
        params.put(
                "granted",
                outlook.gains().stream()
                        .map(g -> g.role() + ": " + g.permission())
                        .toList());
        params.put(
                "policies",
                outlook.policies().stream().map(AuditPolicyChange::policy).toList());
        return params;
    }

    /** So that the plugin stands still for less. */
    private void catchUp(String pluginId) {
        long until = System.nanoTime() + CATCH_UP.toNanos();
        try {
            while (copy.copyBatch(pluginId) && System.nanoTime() < until) {
                // next batch
            }
        } catch (KeeperUnavailableException | HandOverCopy.BrokenChainException e) {
            throw refused(e.getMessage());
        }
    }

    private void copyLastPart(String pluginId, Chain last) {
        long until = System.nanoTime() + LAST_PART.toNanos();
        HandOver now = handOvers.find(pluginId).orElseThrow();
        for (int batches = 0; now.copiedSeq() < last.headSeq(); batches++) {
            if (batches > KeeperOutlooks.LAST_PART / HandOverCopy.BATCH || System.nanoTime() > until) {
                throw refused("The plugin still has " + (last.headSeq() - now.copiedSeq())
                        + " entries that are not copied, which is too many to wait for. Try again in a minute.");
            }
            copy.copyBatch(pluginId);
            now = handOvers.find(pluginId).orElseThrow(() -> refused("The hand-over was given up meanwhile."));
        }
        Long missing = copy.compare(pluginId, until);
        if (missing != null) {
            throw refused(KeeperOutlooks.missing(missing).message());
        }
    }

    /**
     * A destination as it will be here.
     *
     * @param credentials the path of its address among them. They are in memory only, until they are sealed
     */
    private record Arriving(
            Destination destination, AuditDestinationSettings settings, Map<String, String> credentials, boolean on) {

        @Override
        public String toString() {
            return "Arriving[id=" + destination.id() + "]";
        }
    }

    private List<Arriving> arriving(String pluginId, Stopped stopped) {
        List<Destination> last = keepers.askStopped(pluginId, stopped, "destinations", Stopped::destinations);
        return last.stream()
                .map(d -> {
                    AuditDestinationSettings given = KeeperOutlooks.settings(d);
                    Map<String, String> credentials = new HashMap<>(
                            keepers.askStopped(pluginId, stopped, "credentials", s -> s.credentials(d.id())));
                    String path = given.path();
                    if (path != null && !"/".equals(path)) {
                        credentials.put(AuditDestination.URL_PATH, path);
                    }
                    AuditDestinationSettings settings = given.withoutPath();
                    boolean on = d.enabled()
                            && d.pausedBecause() == null
                            && outlooks.hindrance(settings).isEmpty();
                    return new Arriving(d, settings, credentials, on);
                })
                .toList();
    }

    /**
     * Inside the transaction that disables the plugin. The locks are taken in the order in which everything else takes them:
     * access, legal holds, the hand-over, the chain, the places in the trail.
     */
    private void takeOver(
            String pluginId,
            Chain last,
            List<Hold> lastHolds,
            List<Arriving> arriving,
            Keeping keeping,
            AtomicReference<ChainHead> replaced) {
        access.holdStill();
        holds.keep(pluginId, lastHolds);
        HandOver handOver = handOvers
                .lock(pluginId)
                .filter(h -> !h.done()
                        && h.copiedSeq() == last.headSeq()
                        && h.copiedHash().equals(last.headHash()))
                .orElseThrow(() -> refused("The copy of the plugin's chain does not end where the chain ends."));
        ChainState own = chain.lock();
        requireStillFree();
        Long missing = incoming.compare(handOver.comparedSeq(), KeeperOutlooks.LAST_PART)
                .missing();
        if (missing != null) {
            throw refused(KeeperOutlooks.missing(missing).message());
        }
        Instant accountedTo = incoming.newest().orElse(null);
        Actor by = actors.resolve();
        incoming.takePlace();
        chain.continueFrom(
                handOver.firstSeq(),
                handOver.boundaryHash(),
                handOver.purged(),
                last.headSeq(),
                last.headHash(),
                accountedTo,
                now(),
                by.displayName());
        replaced.set(own.headSeq() == 0 ? null : new ChainHead(own.headSeq(), own.headHash()));
        ChainState state = chain.state();
        followers.unfollow(AuditExportModule.ID);
        followers.follow(AuditExportModule.ID, chain.newestPosition(state));
        followers.succeed(AuditExportModule.ID, pluginId);
        arriving.forEach(a -> arrive(a, state));
        for (AuditRoleGain gain : outlooks.gains(keeping)) {
            roles.add(gain.roleId(), gain.role(), gain.permission(), BECAUSE);
        }
        policies.extend(KeeperOutlooks.successors(keeping), by.userId(), by.displayName());
        handOvers.done(pluginId, now());
        log.warn(
                "audit-hand-over done plugin={} entry={} destinations={} holds={}",
                pluginId,
                last.headSeq(),
                arriving.size(),
                lastHolds.size());
    }

    /** The last entry that the replaced chain had, exactly: the record of the switch was written before it stood still. */
    private void recordReplaced(ChainHead replaced, Chain by) {
        if (replaced != null) {
            audit.succeed(
                    begin(
                            "REPLACE_AUDIT_CHAIN",
                            AuditChain.TARGET_TYPE,
                            AuditChain.TARGET,
                            Map.of(
                                    "replacedEntry", replaced.seq(),
                                    "replacedHash", replaced.hash(),
                                    "entry", by.headSeq(),
                                    "hash", by.headHash())),
                    1);
        }
    }

    private void requireStillFree() {
        if (destinations.count() > 0) {
            throw refused("An audit destination was added meanwhile. Delete it first.");
        }
        outlooks.olderReplicas().ifPresent(older -> {
            throw refused(older.message());
        });
    }

    private void arrive(Arriving a, ChainState state) {
        Destination d = a.destination();
        if (d.lastEntry() > state.headSeq()) {
            throw refused("The destination \"" + d.name() + "\" is further than the plugin's chain.");
        }
        long gone = state.firstSeq() - 1 - d.lastEntry();
        long cursor = gone > 0 ? state.firstSeq() - 1 : d.lastEntry();
        destinations.insert(
                d.id(),
                d.name(),
                AuditDestinationKind.valueOf(d.kind().name()),
                a.on(),
                a.settings(),
                a.credentials(),
                cursor);
        String follower = AuditDestinations.follower(d.id());
        followers.follow(follower, chain.positionAt(cursor, state));
        followers.name(follower, AuditDestinations.title(d.name()));
        if (gone > 0) {
            Instant until = incoming(state);
            Instant from = d.lastAt() == null || d.lastAt().isAfter(until) ? until : d.lastAt();
            followers.lost(follower, new AuditGap(gone, from, until));
        }
    }

    /** When the oldest entry there is was written: what is lost is older. */
    private Instant incoming(ChainState state) {
        return chain.after(state.firstSeq() - 1, state.headSeq(), 1).stream()
                .map(ChainEntry::ts)
                .findFirst()
                .orElseGet(this::now);
    }

    private AuditEvent begin(String action, String targetType, String target, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, targetType, target, null, null, params, false);
    }

    /** As the database keeps it. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** One switch: what it does in the transaction, and that the plugin is let go on once that has ended. */
    private final class Run implements Taking {

        private final String pluginId;
        private final AuditEvent event;
        private final Stopped stopped;
        private final Instant commitBy;
        private final Runnable work;
        private final Runnable afterwards;
        private volatile boolean committed;
        private boolean closed;
        private String error = "The plugin was not stopped, so nothing was changed.";

        Run(String pluginId, AuditEvent event, Stopped stopped, Instant commitBy, Runnable work, Runnable afterwards) {
            this.pluginId = pluginId;
            this.event = event;
            this.stopped = stopped;
            this.commitBy = commitBy;
            this.work = work;
            this.afterwards = afterwards;
        }

        @Override
        public void takeOver(String leaving) {
            if (!pluginId.equals(leaving)) {
                return;
            }
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.execute("SET LOCAL statement_timeout = '20s'");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    requireInTime();
                }

                @Override
                public void afterCompletion(int status) {
                    committed = status == STATUS_COMMITTED;
                    // At once: closing the plugin's runtime can take a while.
                    keepers.close(pluginId, stopped);
                }
            });
            try {
                work.run();
                requireInTime();
            } catch (ConflictException e) {
                error = e.getMessage();
                throw e;
            } catch (RuntimeException e) {
                error = e.getClass().getSimpleName();
                throw e;
            }
        }

        /** Later the plugin could have gone on by itself, and entries would be missing. */
        private void requireInTime() {
            if (clock.instant().isAfter(commitBy)) {
                error = "It took too long, so nothing was changed.";
                throw refused("It took too long, so nothing was changed and the plugin goes on. Try again.");
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            keepers.close(pluginId, stopped);
            if (committed) {
                audit.succeed(event, 1);
                afterwards.run();
            } else {
                audit.fail(event, error);
            }
        }
    }

    // ---- afterwards ----------------------------------------------------------------------------------

    @Override
    public void requireMayStart(String pluginId) {
        if (handOvers.find(pluginId).filter(HandOver::done).isPresent()) {
            throw new ConflictException(
                    AuditExportProblems.AUDIT_HANDED_OVER,
                    "The audit chain of the plugin \"" + pluginId
                            + "\" goes on without it. Started again, it would give"
                            + " out the same numbers a second time. Purge its data first.");
        }
    }

    @Override
    public void purged(String pluginId) {
        handOvers.delete(pluginId);
    }
}
