package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.IncomingChain.Compared;
import io.github.sudoitir.rahdar.feature.auditexport.wire.DestinationAddresses;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Destination;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Keeping;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditAccessLoss;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainReplaced;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditDestinationAfter;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditEffect;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditObstacle;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditPolicyChange;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditRoleGain;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditOutlooks;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditOutlooks.Answers;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeeperUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseLimit;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.security.PluginGrants;
import io.github.sudoitir.rahdar.kernel.security.RolePermissionCopies;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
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

    private final AuditOutlooks parts;
    private final AuditHandOvers handOvers;
    private final AuditFollowers followers;
    private final ChainStore chain;
    private final IncomingChain incoming;
    private final DestinationStore destinations;
    private final DestinationAddresses addresses;
    private final VerificationStore verifications;
    private final LifecycleRegistry stores;
    private final DatabaseLimit limit;
    private final RolePermissionCopies roles;
    private final PluginGrants grants;
    private final ApprovalProviderRegistry providers;
    private final PolicyOperationTypes policies;
    private final Clock clock;

    /** The whole of it, also before the hand-over was started. */
    AuditOutlook switching(String pluginId, Optional<HandOver> handOver) {
        Answers answers;
        try {
            answers = parts.ask(pluginId);
        } catch (KeeperUnavailableException e) {
            AuditOutlook unknown = parts.bare(pluginId, AuditEffect.SWITCH, true, handOver, null);
            return AuditOutlooks.withObstacles(
                    unknown, List.of(new AuditObstacle("plugin-unavailable", e.getMessage())));
        }
        return switching(pluginId, handOver, answers);
    }

    /** The same from what the plugin said, which a switch asks while it stands still. */
    AuditOutlook switching(String pluginId, Optional<HandOver> handOver, Answers answers) {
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
        repeatedNames(answers.destinations(), obstacles);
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
                        .map(e -> new AuditPolicyChange(
                                e.policyId(),
                                e.policy(),
                                e.added(),
                                e.traits().stream().map(Trait::name).toList()))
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
        return AuditOutlooks.pinned(
                outlook,
                answers.destinations().stream().map(KeeperOutlooks::pinned).toList());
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

    private static void repeatedNames(List<Destination> all, List<AuditObstacle> obstacles) {
        Set<String> names = new HashSet<>();
        all.stream()
                .map(Destination::name)
                .filter(name -> name != null && !names.add(name))
                .distinct()
                .forEach(name -> obstacles.add(new AuditObstacle(
                        "destination-refused",
                        "Two destinations have the name \"" + name
                                + "\", and here a name is taken once. Rename one in the" + " plugin.")));
    }

    /** All that decides how a destination is spoken to besides its address. What is refused is not taken at all. */
    private static String pinned(Destination d) {
        try {
            return d.kind() + " " + SeenState.key(settings(d).withoutPath());
        } catch (IllegalArgumentException _) {
            return d.kind().name();
        }
    }

    // ---- what is in the way --------------------------------------------------------------------------

    private void inTheWay(Keeping keeping, Optional<HandOver> handOver, List<AuditObstacle> obstacles) {
        parts.olderReplicas().ifPresent(obstacles::add);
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
        Compared compared = incoming.compare(handOver.comparedSeq(), LAST_PART, left <= 0);
        if (compared.missing() != null) {
            obstacles.add(new AuditObstacle(
                    "chain-not-covered",
                    "The audit chain here has a record that the plugin's does not have and that is gone from the audit trail"
                            + " (entry " + compared.missing() + "), so the plugin's cannot take its place."));
        } else if (compared.more()) {
            obstacles.add(new AuditObstacle(
                    "not-copied-yet",
                    "%,d or more entries of the audit chain here are not compared with the plugin's yet, or the plugin is that far behind the audit trail."
                            .formatted(LAST_PART)));
        }
        tooYoung(handOver).ifPresent(obstacles::add);
    }

    /**
     * A verification takes the time from which on a chain has records as the reason why older ones have no entry, but only when that
     * is as long ago as retention may remove entries. Otherwise whoever deletes entries could say the same.
     */
    private Optional<AuditObstacle> tooYoung(HandOver handOver) {
        Instant now = clock.instant();
        return recordsFrom(handOver)
                .filter(from -> followers.newestUpTo(handOver.purged()).isPresent()
                        && !AuditFollowers.canName(from, ChainRetention.LEAST, now, now))
                .map(from -> new AuditObstacle(
                        "chain-too-young",
                        "The plugin's chain begins at " + from
                                + ". Older audit records have no entry in it and would look"
                                + " as if their entries had been removed. That is no longer so "
                                + ChainRetention.LEAST.toDays() + " days after that time."));
    }

    /** From when on the copy has every record of the trail; empty when it has all there are. */
    Optional<Instant> recordsFrom(HandOver handOver) {
        if (handOver.firstSeq() == 1 && handOver.purged().equals(AuditPosition.START)) {
            return Optional.empty();
        }
        // A record can have been written a moment later than one that is behind it in the trail.
        return Stream.of(incoming.beginning(), followers.newestUpTo(handOver.purged()))
                .flatMap(Optional::stream)
                .max(Comparator.naturalOrder());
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
}
