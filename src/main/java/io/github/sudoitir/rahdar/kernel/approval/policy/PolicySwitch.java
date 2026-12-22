package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalModule;
import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.approval.BreakGlass;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.Granted;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.HandOver;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.FailureText;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes.Described;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationQueries;
import io.github.sudoitir.rahdar.kernel.inbox.InboxService;
import io.github.sudoitir.rahdar.kernel.inbox.Notice;
import io.github.sudoitir.rahdar.kernel.inbox.Notice.Severity;
import io.github.sudoitir.rahdar.kernel.plugin.PluginStatusChanged;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import java.sql.Savepoint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The moment the built-in policies take over from a plugin (ADR-0301). What the plugin handed over becomes part of the
 * policies in the transaction that disables it, so there is one moment at which both change. {@link
 * ApprovalProviderRegistry#armed()} asks for the plugin first and for the policies in a later statement: whoever sees the
 * plugin gone sees the policies that came with it.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PolicySwitch implements ApprovalSwitch {

    private final HandOverStore store;
    private final ApprovalPolicyStore policies;
    private final PolicyValidator validator;
    private final PolicySafeguards safeguards;
    private final HandOverGrants grants;
    private final HandedOverRoutes routes;
    private final ApprovalProviderRegistry providers;
    private final HeldOperationQueries requests;
    private final ApproverHeadcount approvers;
    private final BreakGlass breakGlass;
    private final AuditService audit;
    private final TransactionTemplate transactions;
    private final InboxService inbox;
    private final JdbcTemplate jdbc;

    /** The plugins this instance has told about while their policies could not take over. */
    private final Set<String> toldNotYet = ConcurrentHashMap.newKeySet();

    /** What decides afterwards, and what is wrong with it. */
    private record Afterwards(List<PolicyVersion> policies, List<NotTaken> notTaken, List<Obstacle> obstacles) {}

    /** Everything that follows when the plugin stops, as it is stored now. */
    private record Situation(
            Armed plugin,
            Optional<HandOver> handOver,
            List<PolicyVersion> staged,
            Afterwards afterwards,
            List<Granted> given,
            HandOverGrants.Change change,
            List<Described> noticeRoutes) {}

    /** What an approval is for, word for word: the same ids and versions can be handed over again with other content. */
    private record Pinned(
            String pluginId,
            Instant handedOverAt,
            String handedOverBy,
            List<PolicyVersion> policies,
            List<PolicyVersion> staged,
            List<NotTaken> notTaken,
            List<Granted> given,
            List<Granted> gives,
            List<Granted> takesBack,
            List<NoticeRoute> noticeRoutes) {}

    @Override
    public Optional<Outlook> outlook(Set<String> leaving) {
        return leavingProvider(leaving).map(plugin -> {
            // Before the reads, and never inside a transaction: a plugin may take its time to answer.
            boolean holdsNow = providers.enforcing(plugin);
            Situation now = situation(plugin);
            return new Outlook(
                    plugin.id(),
                    holdsNow,
                    now.afterwards().policies().stream()
                            .map(PolicySwitch::takingOver)
                            .toList(),
                    now.afterwards().notTaken(),
                    grants.described(now.given()),
                    now.change().give(),
                    grants.described(now.change().takeBack()),
                    requests.waitingFor(plugin.id()),
                    now.afterwards().obstacles(),
                    now.handOver().map(HandOver::stagedAt).orElse(null),
                    now.handOver().map(HandOver::stagedBy).orElse(null),
                    now.noticeRoutes(),
                    digest(now));
        });
    }

    /** The part of {@link Outlook} that the plugin itself is told when it hands over. */
    record Standing(List<RoleGrant> given, List<Obstacle> obstacles) {}

    /** As things are stored now. It asks the plugin nothing, because the plugin is the one that calls. */
    Standing standing(Armed plugin) {
        Situation now = situation(plugin);
        return new Standing(grants.described(now.given()), now.afterwards().obstacles());
    }

    @Override
    public String follows(Set<String> leaving) {
        try {
            return leavingProvider(leaving)
                    .map(plugin -> digest(situation(plugin)))
                    .orElse(null);
        } catch (RuntimeException e) {
            if (breakGlass.active()) {
                log.warn("approval-policies what follows could not be told; break-glass passes it by", e);
                return null;
            }
            throw e;
        }
    }

    @Override
    public Clearance requireReady(Set<String> leaving, boolean acceptUnheld, String seen) {
        if (breakGlass.active()) {
            return passBy(leaving, acceptUnheld);
        }
        Optional<Armed> plugin = leavingProvider(leaving);
        if (plugin.isEmpty()) {
            return new Clearance(null, acceptUnheld, false);
        }
        Clearance clearance = new Clearance(seen, acceptUnheld, providers.enforcing(plugin.get()));
        Situation now = situation(plugin.get());
        requireSeen(now, seen);
        requireNoObstacle(now);
        requireConfirmed(now, clearance);
        return clearance;
    }

    /** Break-glass is for when something of this is broken, so only a confirmation that can be asked for is. */
    private Clearance passBy(Set<String> leaving, boolean acceptUnheld) {
        Clearance clearance = new Clearance(null, acceptUnheld, true);
        if (!acceptUnheld) {
            try {
                leavingProvider(leaving)
                        .ifPresent(plugin -> requireConfirmed(
                                situation(plugin), new Clearance(null, false, providers.enforcing(plugin))));
            } catch (ConflictException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("approval-policies what follows could not be told; break-glass passes it by", e);
            }
        }
        return clearance;
    }

    @Override
    public void requireReadyNow(String pluginId, Clearance clearance) {
        if (breakGlass.active()) {
            // A read that fails here would undo the removal.
            return;
        }
        approvers.holdStill();
        Optional<Armed> plugin = leavingProvider(Set.of(pluginId));
        if (plugin.isEmpty()) {
            return;
        }
        Situation now = situation(plugin.get());
        requireSeen(now, clearance.follows());
        // Before the count, so that whoever got the plugin's permission since the hand-over is in it.
        grants.apply(now.change());
        Situation synced = situation(plugin.get());
        requireNoObstacle(synced);
        requireConfirmed(synced, clearance);
    }

    private static void requireSeen(Situation now, String seen) {
        if (!digest(now).equals(seen)) {
            throw new StalePreviewException(
                    "What follows when the plugin \"" + now.plugin().id()
                            + "\" stops was changed in the meantime, so it was not stopped. Look at it again.");
        }
    }

    private static void requireNoObstacle(Situation now) {
        List<Obstacle> obstacles = now.afterwards().obstacles();
        if (!obstacles.isEmpty()) {
            throw new ConflictException(
                    obstacles.getFirst().type(),
                    "The plugin \"" + now.plugin().id() + "\" still decides about approvals. "
                            + obstacles.stream().map(Obstacle::detail).collect(Collectors.joining(" ")));
        }
    }

    private static void requireConfirmed(Situation now, Clearance clearance) {
        if (clearance.acceptUnheld()) {
            return;
        }
        String plugin = "\"" + now.plugin().id() + "\"";
        List<NotTaken> notTaken = now.afterwards().notTaken();
        if (!notTaken.isEmpty()) {
            throw unconfirmed("These policies of the plugin " + plugin
                    + " could not be taken over, so what they hold would"
                    + " run without them: "
                    + notTaken.stream()
                            .map(left -> "\"" + (left.name() == null ? left.id() : left.name()) + "\"")
                            .collect(Collectors.joining(", "))
                    + ".");
        }
        if (!clearance.holdsNow()) {
            return;
        }
        if (now.afterwards().policies().isEmpty()) {
            throw unconfirmed("Without the plugin " + plugin
                    + " no change needs a second person any more: no policy takes" + " over.");
        }
        if (now.handOver().isEmpty()) {
            throw unconfirmed(
                    "The plugin " + plugin + " has not handed over its policies since it decides. The ones that"
                            + " are here from before may not hold what it holds.");
        }
    }

    private static ConflictException unconfirmed(String what) {
        return new ConflictException(
                ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED, what + " Send acceptUnheld=true to accept that.");
    }

    // ---- what decides afterwards -----------------------------------------------------------------------

    private Optional<Armed> leavingProvider(Set<String> leaving) {
        return providers.armed().filter(armed -> !armed.builtIn() && leaving.contains(armed.id()));
    }

    private Situation situation(Armed plugin) {
        Optional<HandOver> handOver =
                store.current().filter(waiting -> waiting.pluginId().equals(plugin.id()));
        List<PolicyVersion> staged = handOver.isPresent() ? store.versions() : List.of();
        HandOverGrants.Change change =
                handOver.map(this::plan).orElseGet(() -> new HandOverGrants.Change(List.of(), List.of(), List.of()));
        return new Situation(
                plugin,
                handOver,
                staged,
                afterwards(handOver, staged, change),
                handOver.isPresent() ? store.grants() : List.of(),
                change,
                // Also without a hand-over: a route from before stands aside for the plugin until now.
                routes.startingWithout(plugin.id()));
    }

    private static String digest(Situation now) {
        Pinned pinned = new Pinned(
                now.plugin().id(),
                now.handOver().map(HandOver::stagedAt).orElse(null),
                now.handOver().map(HandOver::stagedBy).orElse(null),
                now.afterwards().policies(),
                now.staged(),
                now.afterwards().notTaken(),
                now.given(),
                now.change().give().stream()
                        .map(grant -> new Granted(grant.roleId(), grant.permission(), grant.heldPermission()))
                        .toList(),
                now.change().takeBack(),
                now.noticeRoutes().stream().map(Described::route).toList());
        return HexFormat.of().formatHex(CanonicalJson.hash("approval-switch", 1, CanonicalJson.writeAnySize(pinned)));
    }

    private Afterwards afterwards(
            Optional<HandOver> handOver, List<PolicyVersion> staged, HandOverGrants.Change change) {
        Map<UUID, Map<Integer, PolicyVersion>> here = new LinkedHashMap<>();
        Map<UUID, PolicyVersion> newest = new LinkedHashMap<>();
        for (PolicyVersion version : policies.all()) {
            here.computeIfAbsent(version.policyId(), _ -> new LinkedHashMap<>()).put(version.version(), version);
            newest.put(version.policyId(), version);
        }
        List<Obstacle> obstacles = new ArrayList<>();
        for (PolicyVersion version : staged) {
            PolicyVersion known =
                    here.getOrDefault(version.policyId(), Map.of()).get(version.version());
            if (known != null && !PolicyTransfer.sameContent(known, version)) {
                obstacles.add(invalid(
                        version,
                        "it was changed here after it was handed over. Withdraw the hand-over and hand over again."));
            }
            newest.merge(version.policyId(), version, (a, b) -> b.version() > a.version() ? b : a);
        }
        List<PolicyVersion> current = newest.values().stream()
                .filter(version -> !version.deleted())
                .sorted(Comparator.comparing(
                                (PolicyVersion version) -> version.policy().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(version -> version.policyId().toString()))
                .toList();
        if (!current.isEmpty()) {
            safeguards.olderRelease().ifPresent(e -> obstacles.add(new Obstacle(e.type(), e.getMessage())));
            // Roles that still get the permission at the switch are not counted yet, so counting would say too few.
            boolean everyoneCounts =
                    change.give().stream().noneMatch(grant -> ApprovalPermissions.DECIDE.equals(grant.permission()));
            if (everyoneCounts) {
                checkApprovers(current, approversLosing(change.takeBack()), obstacles);
            }
            check(current, staged, obstacles);
        }
        return new Afterwards(
                current,
                handOver.stream()
                        .flatMap(h -> h.leftOut().stream())
                        .map(left -> new NotTaken(left.id(), left.name(), left.reason()))
                        .toList(),
                List.copyOf(obstacles));
    }

    private void checkApprovers(List<PolicyVersion> current, Set<UUID> losing, List<Obstacle> obstacles) {
        safeguards.tooFewApprovers(losing).ifPresent(e -> obstacles.add(new Obstacle(e.type(), e.getMessage())));
        for (PolicyVersion policy : current) {
            safeguards
                    .secondFactorMissing(policy.policy())
                    .ifPresent(violation -> obstacles.add(invalid(policy, violation.message())));
        }
    }

    private void check(List<PolicyVersion> current, List<PolicyVersion> staged, List<Obstacle> obstacles) {
        for (PolicyVersion policy : current) {
            if (staged.contains(policy)) {
                List<PolicyVersion> others = current.stream()
                        .filter(other -> !other.policyId().equals(policy.policyId()))
                        .toList();
                // Its types were known when it was handed over. The plugin one of them belongs to may be stopped since.
                validator
                        .validate(policy.policy(), others, policy.policy())
                        .forEach(violation -> obstacles.add(invalid(policy, violation.message())));
            }
        }
    }

    private HandOverGrants.Change plan(HandOver handOver) {
        return grants.plan(handOver.approverPermission(), handOver.managePermission());
    }

    private static Obstacle invalid(PolicyVersion policy, String why) {
        return new Obstacle(
                ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                "The policy \"" + policy.policy().name() + "\" cannot take over: " + why);
    }

    private static TakingOver takingOver(PolicyVersion version) {
        return new TakingOver(
                version.policyId(), version.policy().name(), version.version(), PolicyRows.sentence(version.policy()));
    }

    // ---- the switch ------------------------------------------------------------------------------------

    /** How the policies come to decide, which says what may be taken from roles on the way. */
    private enum Way {
        /** Checked and approved: roles follow the plugin in both directions. */
        CHECKED,
        /** Somebody has to get in, so nobody who may approve is taken away when two are needed. */
        BREAK_GLASS,
        /** Nobody was asked, so nobody loses anything. */
        LATE
    }

    /** Inside the transaction that disables or uninstalls the plugin: what it handed over decides from its commit on. */
    @EventListener
    void onPluginStatusChanged(PluginStatusChanged changed) {
        if (changed.to().desiredActive()) {
            return;
        }
        if (breakGlass.active()) {
            if (!passingBy(() -> takeOverFrom(changed.pluginId(), Way.BREAK_GLASS))) {
                passingBy(() -> tellNotYet(changed.pluginId()));
            }
        } else {
            takeOverFrom(changed.pluginId(), Way.CHECKED);
        }
    }

    private void takeOverFrom(String pluginId, Way way) {
        store.current().filter(handOver -> handOver.pluginId().equals(pluginId)).ifPresent(handOver -> {
            approvers.holdStill();
            takeOver(handOver, way);
        });
    }

    /**
     * Runs it so that a failure undoes only it and not the removal of the plugin around it. What still waits then takes
     * over by {@link #settle} once it can be read.
     *
     * @return whether it worked
     */
    private boolean passingBy(Runnable work) {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            Savepoint before = connection.setSavepoint();
            try {
                work.run();
                connection.releaseSavepoint(before);
                return true;
            } catch (RuntimeException e) {
                connection.rollback(before);
                log.error("approval-policies could not take over; break-glass passes it by, and it is tried again", e);
                return false;
            }
        }));
    }

    /**
     * An instance changed a plugin. Usually nothing waits any more, and then this is one read. On a thread of its own: it
     * can wait for the lock of access changes, and the messages between instances must not wait with it.
     */
    @EventListener(condition = "#signal.kind() == 'plugins'")
    void onPluginsChanged(ReplicaSignal signal) {
        Thread.ofVirtual().name("approval-hand-over").start(() -> {
            try {
                settle();
            } catch (RuntimeException e) {
                log.warn("approval-policies what waits could not take over; the job tries again", e);
            }
        });
    }

    /**
     * Lets policies take over that were left waiting: an instance of an older release disabled the plugin and did not know
     * about them, or break-glass did while they could not be read. In between nothing was held, so people are told. Run
     * when a plugin changes and by the {@code approval-hand-over} job.
     */
    public void settle() {
        Optional<HandOver> waiting = store.current().filter(this::isOver);
        if (waiting.isEmpty()) {
            return;
        }
        String plugin = waiting.get().pluginId();
        AuditEvent event = audit.begin(
                Actor.ofSystem(),
                "TAKE_OVER_APPROVAL_POLICIES",
                "PLUGIN",
                plugin,
                null,
                null,
                Map.of("late", true),
                false);
        Optional<Integer> moved;
        try {
            moved = Objects.requireNonNull(transactions.execute(status -> {
                approvers.holdStill();
                return store.current().filter(this::isOver).map(handOver -> takeOver(handOver, Way.LATE));
            }));
        } catch (RuntimeException e) {
            audit.fail(event, FailureText.of(e));
            if (!toldNotYet.contains(plugin)) {
                tellNotYet(plugin);
                toldNotYet.add(plugin);
            }
            throw e;
        }
        toldNotYet.remove(plugin);
        if (moved.isEmpty()) {
            audit.refuse(event, "Another instance did it.");
            return;
        }
        audit.succeed(event, moved.get());
        tell(plugin);
    }

    private void tell(String plugin) {
        tell(
                "approval.late-hand-over",
                "Changes may have run without approval",
                "The plugin " + plugin
                        + " was stopped and its approval policies took over only now. Check the audit log for"
                        + " what ran in between.",
                "late-hand-over:" + plugin,
                plugin);
    }

    /** While it lasts, and not only once it is over. A plugin that never decided leaves nothing behind. */
    private void tellNotYet(String plugin) {
        if (!providers.isProviderPlugin(plugin)) {
            return;
        }
        tell(
                "approval.hand-over-failed",
                "Changes may run without approval now",
                "The plugin " + plugin
                        + " was stopped and its approval policies could not take over. It is tried again every"
                        + " half minute; the server log says why it fails.",
                "hand-over-failed:" + plugin,
                plugin);
    }

    private void tell(String kind, String title, String body, String dedupeKey, String plugin) {
        Notice notice = new Notice(kind, Severity.DANGER, title, body, null, dedupeKey, Map.of("plugin", plugin), null);
        for (String permission : List.of(ApprovalPermissions.DECIDE, ApprovalPermissions.MANAGE)) {
            inbox.postToHolders(ApprovalModule.ID, notice, permission, null, List.of());
        }
    }

    private boolean isOver(HandOver handOver) {
        return providers
                .armed()
                .filter(armed -> armed.id().equals(handOver.pluginId()))
                .isEmpty();
    }

    /** In the caller's transaction, under the lock of access changes. */
    private int takeOver(HandOver handOver, Way way) {
        HandOverGrants.Change change = plan(handOver);
        int moved = store.takeOver();
        grants.give(change);
        if (way != Way.LATE) {
            grants.takeBack(way == Way.CHECKED ? change.takeBack() : withoutLockingOut(change.takeBack()));
        }
        routes.settled(handOver.pluginId());
        store.clear();
        log.warn(
                "approval-policies take over from plugin={} versions={} policies={} way={}",
                handOver.pluginId(),
                moved,
                policies.current().size(),
                way);
        return moved;
    }

    private static Set<UUID> approversLosing(List<Granted> takeBack) {
        return takeBack.stream()
                .filter(granted -> ApprovalPermissions.DECIDE.equals(granted.permission()))
                .map(Granted::roleId)
                .collect(Collectors.toSet());
    }

    /** All of it, except the permission to approve when fewer than two people would have it. */
    private List<Granted> withoutLockingOut(List<Granted> takeBack) {
        Set<UUID> losing = approversLosing(takeBack);
        if (losing.isEmpty() || approvers.holdingWithout(ApprovalPermissions.DECIDE, losing) >= ApproverPool.QUORUM) {
            return takeBack;
        }
        log.warn(
                "approval-policies {} role(s) keep the permission to approve, or too few people would have it",
                losing.size());
        return takeBack.stream()
                .filter(granted -> !ApprovalPermissions.DECIDE.equals(granted.permission()))
                .toList();
    }
}
