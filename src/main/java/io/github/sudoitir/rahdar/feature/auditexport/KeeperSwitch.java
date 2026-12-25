package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.KeeperOutlooks.Around;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Chain;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Destination;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Keeping;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Stopped;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifference;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifferences;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditPolicyChange;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditRoleGain;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.Taking;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditKeepers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditOutlooks;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditOutlooks.Answers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditTakeover;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeeperUnavailableException;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeptHolds;
import io.github.sudoitir.rahdar.kernel.auditfeed.Standstill;
import io.github.sudoitir.rahdar.kernel.auditfeed.Standstill.Work;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The moment the product goes on with the chain and the destinations of a plugin (ADR-0308): the last entries are copied while
 * the plugin stands still, and the product takes over in the transaction that disables it. {@link Standstill} is what ends both
 * together.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class KeeperSwitch implements AuditTakeover {

    /** Copying the last part takes at most this long. */
    private static final Duration LAST_PART = Duration.ofSeconds(15);

    /** How long to catch up before the plugin has to stop. */
    private static final Duration CATCH_UP = Duration.ofSeconds(10);

    private static final String BECAUSE = "audit hand-over";

    private final KeeperOutlooks outlooks;
    private final Standstill standstill;
    private final HandOverCopy copy;
    private final IncomingVerification verification;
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
    private final Clock clock;

    @Override
    public AuditOutlook outlook(String pluginId, HandOver handOver, Set<String> leaving) {
        return outlooks.switching(pluginId, Optional.of(handOver), leaving);
    }

    @Override
    public void givenUp() {
        incoming.clear();
    }

    // ---- the switch ----------------------------------------------------------------------------------

    @Override
    public Taking begin(AuditOutlook seen, Set<String> leaving) {
        String pluginId = seen.pluginId();
        catchUp(pluginId);
        AuditEvent event = begin(AuditChain.START, AuditChain.TARGET_TYPE, AuditChain.TARGET, origin(seen));
        Standstill.Plugin plugin = standstill.stop(pluginId, event);
        try {
            copyLastPart(pluginId, plugin.chain());
            Answers last = new Answers(
                    with(plugin.chain(), keepers.ask(pluginId, "chain", AuditKeeper::keeping)),
                    plugin.ask("holds", Stopped::holds),
                    plugin.ask("destinations", Stopped::destinations));
            Around around = outlooks.around(last.destinations(), leaving, seen.policies());
            // Here too, because plugins that depend on this one are disabled before it.
            requireSeen(seen, handOvers.find(pluginId).orElseThrow(), last, around);
            List<Arriving> arriving = arriving(plugin, last.destinations());
            AtomicReference<ChainHead> replaced = new AtomicReference<>();
            return standstill.taking(
                    plugin,
                    event,
                    new Work(
                            () -> takeOver(seen, last, around, arriving, replaced),
                            () -> handOvers
                                    .find(pluginId)
                                    .filter(HandOver::done)
                                    .isPresent(),
                            () -> {
                                recordReplaced(replaced.get(), plugin.chain());
                                return outcome(pluginId, arriving);
                            }));
        } catch (RuntimeException e) {
            throw standstill.failed(plugin, event, e);
        }
    }

    private static Keeping with(Chain chain, Keeping keeping) {
        return new Keeping(
                chain,
                keeping.retention(),
                keeping.destinationsPermission(),
                keeping.holdsPermission(),
                keeping.operationTypes(),
                keeping.alertChannels(),
                keeping.notCarried());
    }

    /** Only what was seen may happen. */
    private AuditOutlook requireSeen(AuditOutlook seen, HandOver handOver, Answers last, Around around) {
        AuditOutlook now = outlooks.switching(seen.pluginId(), Optional.of(handOver), last, around);
        AuditOutlooks.requireNothingInTheWay(now);
        if (!now.follows().equals(seen.follows())) {
            throw AuditOutlooks.stale();
        }
        return now;
    }

    /** What nobody could say before the plugin stood still: only then it gives credentials, and only then its chain ends. */
    private Map<String, Object> outcome(String pluginId, List<Arriving> arriving) {
        Map<String, Object> detail = new LinkedHashMap<>();
        List<String> names = arriving.stream()
                .filter(a -> !a.complete())
                .map(a -> a.destination().name())
                .toList();
        if (!names.isEmpty()) {
            detail.put("pausedWithoutCredentials", names);
        }
        handOvers.find(pluginId).flatMap(IncomingVerification::differences).ifPresent(d -> {
            detail.put("differences", d.count());
            detail.put("firstDifference", d.first());
            detail.put("kindsOfDifference", kinds(d));
        });
        return detail.isEmpty() ? null : detail;
    }

    private static List<String> kinds(AuditChainDifferences differences) {
        return differences.kinds().stream().map(AuditChainDifference::code).toList();
    }

    /** What the trail says about where the chain begins, which its verification looks for (ADR-0306). */
    private Map<String, Object> origin(AuditOutlook outlook) {
        HandOver handOver = handOvers.find(outlook.pluginId()).orElseThrow();
        Map<String, Object> params = new LinkedHashMap<>();
        incoming.recordsFrom(handOver).ifPresent(at -> params.put(AuditChain.RECORDS_FROM, at.toString()));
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
        params.put("notCarried", outlook.notCarried());
        if (outlook.differences() != null) {
            params.put("differences", outlook.differences().count());
            params.put("firstDifference", outlook.differences().first());
            params.put("kindsOfDifference", kinds(outlook.differences()));
        }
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
            throw Standstill.refused(e.getMessage());
        }
    }

    private void copyLastPart(String pluginId, Chain last) {
        long until = System.nanoTime() + LAST_PART.toNanos();
        HandOver now = handOvers.find(pluginId).orElseThrow();
        for (int batches = 0; now.copiedSeq() < last.headSeq(); batches++) {
            if (batches > KeeperOutlooks.LAST_PART / HandOverCopy.BATCH || System.nanoTime() > until) {
                throw Standstill.refused("The plugin still has " + (last.headSeq() - now.copiedSeq())
                        + " entries that are not copied, which is too many to wait for. Try again in a minute.");
            }
            try {
                copy.copyBatch(pluginId);
            } catch (HandOverCopy.BrokenChainException e) {
                throw Standstill.refused(e.getMessage());
            }
            now = handOvers
                    .find(pluginId)
                    .orElseThrow(() -> Standstill.refused("The hand-over was given up meanwhile."));
        }
        copy.compare(pluginId, until);
        while (verification.step(pluginId)) {
            if (System.nanoTime() > until) {
                throw Standstill.refused(
                        "What was copied is still being compared with the audit trail, which is too much to"
                                + " wait for. Try again in a minute.");
            }
        }
    }

    /**
     * A destination as it will be here.
     *
     * @param credentials the path of its address among them. They are in memory only, until they are sealed
     */
    private record Arriving(
            Destination destination,
            AuditDestinationSettings settings,
            Map<String, String> credentials,
            boolean complete) {

        @Override
        public String toString() {
            return "Arriving[id=" + destination.id() + "]";
        }
    }

    private List<Arriving> arriving(Standstill.Plugin plugin, List<Destination> last) {
        return last.stream()
                .map(d -> {
                    AuditDestinationSettings given = KeeperOutlooks.settings(d);
                    AuditDestinationKind kind =
                            AuditDestinationKind.valueOf(d.kind().name());
                    Map<String, String> credentials = new HashMap<>();
                    Map<String, String> answer = plugin.ask("credentials", s -> s.credentials(d.id()));
                    kind.secretNames().stream()
                            .filter(name -> answer != null
                                    && answer.get(name) != null
                                    && !answer.get(name).isBlank())
                            .forEach(name -> credentials.put(name, answer.get(name)));
                    boolean complete = AuditDestinations.isComplete(kind, given, credentials.keySet());
                    String path = given.path();
                    if (path != null && !"/".equals(path)) {
                        credentials.put(AuditDestination.URL_PATH, path);
                    }
                    return new Arriving(d, given.withoutPath(), credentials, complete);
                })
                .toList();
    }

    /**
     * Inside the transaction that disables the plugin. The locks are taken in the order in which everything else takes them:
     * access, legal holds, the hand-over, the chain, the places in the trail. Under them, and with the plugin standing still,
     * what follows is worked out again: only what was seen may happen.
     */
    private void takeOver(
            AuditOutlook seen,
            Answers last,
            Around around,
            List<Arriving> arriving,
            AtomicReference<ChainHead> replaced) {
        String pluginId = seen.pluginId();
        Chain end = last.keeping().chain();
        Standstill.waitingFor("the access rights, because somebody was changing them", access::holdStill);
        holds.keep(pluginId, last.holds());
        HandOver handOver = Standstill.waitingFor(
                        "the copy of the plugin's chain, because it was being added to", () -> handOvers.lock(pluginId))
                .filter(h -> !h.done()
                        && IncomingVerification.through(h) == h.copiedSeq()
                        && h.copiedSeq() == end.headSeq()
                        && h.copiedHash().equals(end.headHash()))
                .orElseThrow(() -> Standstill.refused(
                        "The copy of the plugin's chain does not end where the chain ends. Try again."));
        ChainState own = Standstill.waitingFor(
                "the state of the audit chain, because it was being added to or a verification began", chain::lock);
        // Or it could delete a record that is to be chained from the trail once this is done.
        Standstill.waitingFor("the audit trail, because retention was deleting old records", followers::holdPurges);
        AuditOutlook now = requireSeen(seen, handOver, last, around);
        Instant accountedTo = incoming.newest().orElse(null);
        Actor by = actors.resolve();
        incoming.takePlace();
        chain.continueFrom(
                handOver.firstSeq(),
                handOver.boundaryHash(),
                handOver.purged(),
                end.headSeq(),
                end.headHash(),
                accountedTo,
                now(),
                by.displayName());
        replaced.set(own.headSeq() == 0 ? null : new ChainHead(own.headSeq(), own.headHash()));
        ChainState state = chain.state();
        followers.unfollow(AuditExportModule.ID);
        followers.follow(AuditExportModule.ID, chain.newestPosition(state));
        followers.succeed(AuditExportModule.ID, pluginId);
        for (int i = 0; i < arriving.size(); i++) {
            Arriving a = arriving.get(i);
            arrive(a, a.complete() && !now.destinations().get(i).paused(), state);
        }
        for (AuditRoleGain gain : now.gains()) {
            roles.add(gain.roleId(), gain.role(), gain.permission(), BECAUSE);
        }
        policies.extend(KeeperOutlooks.successors(last.keeping()), by.userId(), by.displayName());
        handOvers.done(pluginId, now());
        log.warn(
                "audit-hand-over done plugin={} entry={} destinations={} holds={}",
                pluginId,
                end.headSeq(),
                arriving.size(),
                last.holds().size());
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

    private void arrive(Arriving a, boolean on, ChainState state) {
        Destination d = a.destination();
        long gone = state.firstSeq() - 1 - d.lastEntry();
        long cursor = gone > 0 ? state.firstSeq() - 1 : d.lastEntry();
        destinations.insert(
                d.id(),
                d.name(),
                AuditDestinationKind.valueOf(d.kind().name()),
                on,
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
}
