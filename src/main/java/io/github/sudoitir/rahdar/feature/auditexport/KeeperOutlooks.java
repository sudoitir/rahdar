package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.wire.DestinationAddresses;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Destination;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Hold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Keeping;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditAccessLoss;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainReplaced;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditDestinationAfter;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditEffect;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditObstacle;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditPolicyChange;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditRoleGain;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditKeepers;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeeperUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseLimit;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import io.github.sudoitir.rahdar.kernel.security.PluginGrants;
import io.github.sudoitir.rahdar.kernel.security.RolePermissionCopies;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Says beforehand what follows when a plugin that keeps the audit trail stops (ADR-0308). It changes nothing. */
@Component
@RequiredArgsConstructor
class KeeperOutlooks {

    /** The switch copies at most this many entries itself, while the plugin stands still. */
    static final int LAST_PART = 5000;

    private static final String WAS_OFF = "It is off in the plugin.";

    private final AuditHandOvers handOvers;
    private final AuditKeepers keepers;
    private final ChainStore chain;
    private final IncomingChain incoming;
    private final DestinationStore destinations;
    private final DestinationAddresses addresses;
    private final VerificationStore verifications;
    private final LifecycleRegistry stores;
    private final DatabaseLimit limit;
    private final ReplicaRegistry replicas;
    private final RolePermissionCopies roles;
    private final PluginGrants grants;
    private final ApprovalProviderRegistry providers;
    private final PolicyOperationTypes policies;

    /** What an approval is for. How far the copy is and how many entries there are goes on moving. */
    private record Pinned(
            String pluginId,
            AuditEffect effect,
            boolean running,
            List<PinnedDestination> destinations,
            boolean replaces,
            List<AuditRoleGain> gains,
            List<AuditPolicyChange> policies,
            List<String> notCarried) {}

    private record PinnedDestination(String id, String name, String address, boolean paused, boolean losesSome) {}

    /** What the plugin says, asked once. */
    record Answers(Keeping keeping, List<Hold> holds, List<Destination> destinations) {

        int activeHolds() {
            return (int) holds.stream().filter(h -> h.releasedAt() == null).count();
        }
    }

    Answers ask(String pluginId) {
        return new Answers(
                keepers.ask(pluginId, "chain", AuditKeeper::keeping),
                keepers.ask(pluginId, "holds", AuditKeeper::holds),
                keepers.ask(pluginId, "destinations", AuditKeeper::destinations));
    }

    /** What follows when {@code pluginId} stops, or empty when that is not about the audit trail. */
    Optional<AuditOutlook> whenStopped(String pluginId, boolean uninstall) {
        Optional<HandOver> handOver = handOvers.find(pluginId);
        if (handOver.filter(HandOver::done).isPresent()) {
            return Optional.empty();
        }
        boolean running = keepers.isRunning(pluginId);
        if (running && handOver.isPresent()) {
            return Optional.of(switching(pluginId, handOver));
        }
        if (!uninstall) {
            return running || handOver.isPresent()
                    ? Optional.of(bare(pluginId, AuditEffect.PAUSE, running, handOver, null))
                    : Optional.empty();
        }
        if (running) {
            return Optional.of(ending(pluginId));
        }
        // What does not run cannot say what it holds. One that runs but cannot hand over ends its holds, as it always
        // did.
        boolean mayHold = handOvers
                .installed(pluginId)
                .filter(plugin -> plugin.holdsRecords() && !plugin.active())
                .isPresent();
        return mayHold || handOver.isPresent()
                ? Optional.of(bare(pluginId, AuditEffect.KEEP_HOLDS, false, handOver, null))
                : Optional.empty();
    }

    private AuditOutlook ending(String pluginId) {
        try {
            Answers answers = ask(pluginId);
            return bare(pluginId, AuditEffect.KEEP_HOLDS, true, Optional.empty(), answers);
        } catch (KeeperUnavailableException _) {
            return bare(pluginId, AuditEffect.KEEP_HOLDS, false, Optional.empty(), null);
        }
    }

    /** The whole of it, also before the hand-over was started. */
    AuditOutlook switching(String pluginId, Optional<HandOver> handOver) {
        Answers answers;
        try {
            answers = ask(pluginId);
        } catch (KeeperUnavailableException e) {
            AuditOutlook unknown = bare(pluginId, AuditEffect.SWITCH, true, handOver, null);
            return withObstacles(unknown, List.of(new AuditObstacle("plugin-unavailable", e.getMessage())));
        }
        return switching(pluginId, handOver, answers);
    }

    private AuditOutlook switching(String pluginId, Optional<HandOver> handOver, Answers answers) {
        Keeping keeping = answers.keeping();
        List<AuditObstacle> obstacles = new ArrayList<>();
        long first = handOver.map(HandOver::firstSeq).orElse(keeping.chain().firstSeq());
        List<AuditDestinationAfter> after = answers.destinations().stream()
                .map(d -> after(d, keeping.chain().headSeq(), first, obstacles))
                .toList();
        permission(pluginId, keeping.destinationsPermission(), obstacles);
        permission(pluginId, keeping.holdsPermission(), obstacles);
        keeping.operationTypes().values().stream()
                .filter(type -> !policies.knows(type))
                .forEach(type -> obstacles.add(new AuditObstacle(
                        "unknown-operation", "The plugin names the operation \"" + type + "\", which there is not.")));
        inTheWay(keeping, handOver, obstacles);
        handOver.ifPresentOrElse(h -> behind(h, keeping, obstacles), () -> room(keeping, obstacles));
        ChainState own = chain.state();
        List<AuditRoleGain> gains =
                obstacles.stream().anyMatch(o -> "wrong-permission".equals(o.code())) ? List.of() : gains(keeping);
        AuditOutlook outlook = new AuditOutlook(
                pluginId,
                AuditEffect.SWITCH,
                true,
                handOver.map(HandOver::startedAt).orElse(null),
                keeping.chain().headSeq() - keeping.chain().firstSeq() + 1,
                handOver.map(h -> h.copiedSeq() - h.firstSeq() + 1).orElse(0L),
                keeping.chain().bytes(),
                answers.activeHolds(),
                after,
                own.headSeq() == 0 ? null : new AuditChainReplaced(own.headSeq(), own.headHash()),
                gains,
                losses(pluginId),
                policies.plan(successors(keeping)).stream()
                        .map(e -> new AuditPolicyChange(e.policyId(), e.policy(), e.added()))
                        .toList(),
                keeping.operationTypes().isEmpty()
                        ? null
                        : policies.decidingPlugin()
                                .filter(id -> !id.equals(pluginId))
                                .orElse(null),
                keeping.alertChannels(),
                keeping.notCarried(),
                List.copyOf(obstacles),
                "");
        return pinned(outlook);
    }

    static Map<String, Set<String>> successors(Keeping keeping) {
        return keeping.operationTypes().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> Set.of(e.getValue())));
    }

    List<AuditRoleGain> gains(Keeping keeping) {
        return Stream.of(
                        gains(keeping.destinationsPermission(), AuditExportPermissions.FORWARD),
                        gains(keeping.destinationsPermission(), AuditExportPermissions.CHAIN),
                        gains(keeping.holdsPermission(), AuditFeedPermissions.HOLD))
                .flatMap(List::stream)
                .toList();
    }

    private List<AuditRoleGain> gains(String held, String wanted) {
        return held == null
                ? List.of()
                : roles.lacking(held, wanted).stream()
                        .map(role -> new AuditRoleGain(role.id(), role.name(), wanted, held))
                        .toList();
    }

    private List<AuditAccessLoss> losses(String pluginId) {
        return grants.ofPlugin(pluginId).stream()
                .map(h -> new AuditAccessLoss(h.name(), h.token(), h.permissions()))
                .toList();
    }

    /** Any other permission, such as one of the product's own, would give a right to people who never had it. */
    private void permission(String pluginId, String permission, List<AuditObstacle> obstacles) {
        if (permission != null
                && !(permission.startsWith(pluginId + ":")
                        && providers.declaresGlobalPermission(pluginId, permission))) {
            obstacles.add(new AuditObstacle(
                    "wrong-permission",
                    "The plugin names the permission \"" + permission
                            + "\", which it does not declare for the whole installation."));
        }
    }

    // ---- destinations --------------------------------------------------------------------------------

    private AuditDestinationAfter after(Destination d, long head, long first, List<AuditObstacle> obstacles) {
        String address = "";
        String because = d.enabled() ? d.pausedBecause() : WAS_OFF;
        try {
            AuditDestinationSettings settings = settings(d);
            address = settings.shownAddress();
            because = because != null ? because : hindrance(settings).orElse(null);
        } catch (IllegalArgumentException e) {
            obstacles.add(new AuditObstacle(
                    "destination-refused",
                    "The destination \"" + d.name() + "\" cannot be taken: " + e.getMessage()
                            + ". Change or delete it in the plugin."));
        }
        if (d.lastEntry() > head) {
            obstacles.add(new AuditObstacle(
                    "destination-refused",
                    "The destination \"" + d.name() + "\" is further than the plugin's chain, so its place is wrong."));
        }
        return new AuditDestinationAfter(
                d.id(),
                d.name(),
                address,
                because != null,
                because,
                Math.max(0, head - Math.max(d.lastEntry(), first - 1)),
                Math.max(0, first - 1 - d.lastEntry()),
                // The id of a document is made another way than plugins do.
                d.kind() == AuditKeeper.DestinationKind.ELASTIC);
    }

    Optional<String> hindrance(AuditDestinationSettings settings) {
        return addresses.hindrance(
                settings.url() == null
                        ? URI.create("socket://" + bracketed(settings.target()) + ":" + settings.targetPort())
                        : settings.address(null));
    }

    private static String bracketed(String host) {
        return host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    /** As the plugin says it, the path of the address included. */
    static AuditDestinationSettings settings(Destination d) {
        if (d.name() == null || d.name().isBlank() || d.name().length() > AuditDestinations.MAX_NAME) {
            throw new IllegalArgumentException("name: must be 1 to " + AuditDestinations.MAX_NAME + " characters");
        }
        Map<String, String> s = d.settings();
        AuditDestinationSettings settings = new AuditDestinationSettings(
                s.get("host"),
                number(s, "port"),
                number(s, "facility"),
                s.get("structuredDataId"),
                s.get("hostname"),
                s.get("url"),
                s.get("index"),
                s.get("username"),
                s.get("sourceType"),
                s.get("caPem"));
        settings.requireValid(AuditDestinationKind.valueOf(d.kind().name()));
        return settings.withCertificatesOnly();
    }

    private static Integer number(Map<String, String> settings, String field) {
        String value = settings.get(field);
        try {
            return value == null ? null : Integer.valueOf(value);
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException("settings." + field + ": is not a number");
        }
    }

    // ---- what is in the way --------------------------------------------------------------------------

    private void inTheWay(Keeping keeping, Optional<HandOver> handOver, List<AuditObstacle> obstacles) {
        olderReplicas().ifPresent(obstacles::add);
        if (destinations.count() > 0) {
            obstacles.add(new AuditObstacle(
                    "destinations-here",
                    "There are audit destinations already, and their places are numbers of the chain that would be"
                            + " replaced. Delete them first."));
        }
        if (verifications.running().isPresent()) {
            obstacles.add(new AuditObstacle(
                    "verification-running", "The audit chain is being verified. Wait for that or cancel it."));
        }
        Duration here = stores.retention(ChainRetention.ID).orElse(null);
        if (here != null && (keeping.retention() == null || keeping.retention().compareTo(here) > 0)) {
            obstacles.add(new AuditObstacle(
                    "retention-shorter",
                    "The plugin keeps its chain "
                            + (keeping.retention() == null
                                    ? "for ever"
                                    : keeping.retention().toDays() + " days")
                            + ", and here entries are deleted after " + here.toDays()
                            + " days. Raise the retention of the audit chain first."));
        }
        handOvers.all().stream()
                .filter(other -> !other.done())
                .filter(other -> handOver.filter(h -> h.pluginId().equals(other.pluginId()))
                        .isEmpty())
                .findFirst()
                .ifPresent(other -> obstacles.add(new AuditObstacle(
                        "other-hand-over",
                        "The plugin \"" + other.pluginId() + "\" is handing over. Only one can at a time.")));
    }

    /** One that joins later does no harm: it does not know the copy, and after the switch the chain is where it looks. */
    Optional<AuditObstacle> olderReplicas() {
        List<Replica> older = replicas.without(ReplicaRegistry.AUDIT_HAND_OVER);
        return older.isEmpty()
                ? Optional.empty()
                : Optional.of(new AuditObstacle(
                        "releases-differ",
                        "An older release still runs ("
                                + older.stream()
                                        .map(r -> r.version() + " on " + r.host())
                                        .distinct()
                                        .sorted()
                                        .collect(Collectors.joining(", "))
                                + "). Finish the upgrade first."));
    }

    private void behind(HandOver handOver, Keeping keeping, List<AuditObstacle> obstacles) {
        if (handOver.problem() != null) {
            obstacles.add(new AuditObstacle("copy-stopped", handOver.problem()));
        }
        long left = keeping.chain().headSeq() - handOver.copiedSeq();
        if (left > LAST_PART) {
            obstacles.add(new AuditObstacle(
                    "not-copied-yet", "%,d entries of the plugin's chain are still to be copied.".formatted(left)));
            return;
        }
        Long missing = incoming.compare(handOver.comparedSeq(), LAST_PART).missing();
        if (missing != null) {
            obstacles.add(missing(missing));
        }
    }

    static AuditObstacle missing(long entry) {
        return new AuditObstacle(
                "chain-not-covered",
                "The audit chain here has a record that the plugin's does not have (entry " + entry
                        + "), so the plugin's cannot take its place.");
    }

    private void room(Keeping keeping, List<AuditObstacle> obstacles) {
        DatabaseLimit.Size size = limit.size();
        if (size.limitBytes() == null) {
            return;
        }
        long copy = Objects.requireNonNullElse(keeping.chain().bytes(), 0L);
        if ((size.bytes() + copy) * 100.0 / size.limitBytes() >= DatabaseLimit.WARN_PERCENT) {
            obstacles.add(new AuditObstacle(
                    "database-full",
                    "The database would be at %d percent of its limit or more with a copy of the chain in it. Make room"
                                    .formatted(DatabaseLimit.WARN_PERCENT)
                            + " or raise the limit."));
        }
    }

    // ---- the rest ------------------------------------------------------------------------------------

    /** @param answers null when the plugin could not be asked, or did not have to be */
    private AuditOutlook bare(
            String pluginId, AuditEffect effect, boolean running, Optional<HandOver> handOver, Answers answers) {
        List<AuditObstacle> obstacles =
                effect == AuditEffect.KEEP_HOLDS ? olderReplicas().stream().toList() : List.of();
        AuditOutlook outlook = new AuditOutlook(
                pluginId,
                effect,
                running,
                handOver.map(HandOver::startedAt).orElse(null),
                answers == null
                        ? 0
                        : answers.keeping().chain().headSeq()
                                - answers.keeping().chain().firstSeq()
                                + 1,
                handOver.map(h -> h.copiedSeq() - h.firstSeq() + 1).orElse(0L),
                null,
                answers == null ? null : answers.activeHolds(),
                answers == null
                        ? List.of()
                        : answers.destinations().stream()
                                .map(d -> new AuditDestinationAfter(d.id(), d.name(), "", true, null, 0, 0, false))
                                .toList(),
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                answers == null ? List.of() : answers.keeping().alertChannels(),
                answers == null ? List.of() : answers.keeping().notCarried(),
                obstacles,
                "");
        return pinned(outlook);
    }

    static AuditOutlook withObstacles(AuditOutlook o, List<AuditObstacle> obstacles) {
        return copy(o, obstacles, o.follows());
    }

    private static AuditOutlook pinned(AuditOutlook o) {
        return copy(
                o,
                o.obstacles(),
                SeenState.key(new Pinned(
                        o.pluginId(),
                        o.effect(),
                        o.running(),
                        o.destinations().stream()
                                .map(d -> new PinnedDestination(
                                        d.id().toString(), d.name(), d.address(), d.paused(), d.lost() > 0))
                                .toList(),
                        o.replaces() != null,
                        o.gains(),
                        o.policies(),
                        o.notCarried())));
    }

    private static AuditOutlook copy(AuditOutlook o, List<AuditObstacle> obstacles, String follows) {
        return new AuditOutlook(
                o.pluginId(),
                o.effect(),
                o.running(),
                o.startedAt(),
                o.chainEntries(),
                o.copied(),
                o.bytes(),
                o.activeHolds(),
                o.destinations(),
                o.replaces(),
                o.gains(),
                o.losses(),
                o.policies(),
                o.policiesElsewhere(),
                o.alertChannels(),
                o.notCarried(),
                obstacles,
                follows);
    }
}
