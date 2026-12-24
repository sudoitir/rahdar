package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Destination;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Hold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Keeping;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditAccessLoss;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifference;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifferences;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditDestinationAfter;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditEffect;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditObstacle;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditPolicyChange;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditRoleGain;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The parts of an {@link AuditOutlook} that are the same whether the product goes on with the chain or keeps the holds alone. */
@Component
@RequiredArgsConstructor
public class AuditOutlooks {

    private final AuditKeepers keepers;
    private final ReplicaRegistry replicas;

    /** What an approval is for. How far the copy is and how many entries there are goes on moving. */
    private record Pinned(
            String pluginId,
            AuditEffect effect,
            boolean running,
            List<PinnedDestination> destinations,
            boolean replaces,
            PinnedDifferences differences,
            List<AuditRoleGain> gains,
            List<AuditAccessLoss> losses,
            List<AuditPolicyChange> policies,
            String policiesElsewhere,
            List<String> alertChannels,
            List<String> notCarried) {}

    /** @param settings whatever else decides where it is and how it is spoken to, and nothing secret */
    private record PinnedDestination(
            String id, String name, String address, boolean paused, boolean losesSome, String settings) {}

    /**
     * A plugin that writes every entry a little differently adds one with each record, and could never be left if the exact count
     * had to stay the same. So what was seen holds until there are twice as many, an earlier one is found, or one of another
     * kind: a record that is missing is not what somebody accepted who saw a field that is written differently.
     */
    private record PinnedDifferences(long entry, String first, int doublings, List<String> kinds) {

        static PinnedDifferences of(AuditChainDifferences d) {
            return d == null
                    ? null
                    : new PinnedDifferences(
                            d.entry(),
                            d.first(),
                            Long.SIZE - Long.numberOfLeadingZeros(d.count()),
                            d.kinds().stream().map(AuditChainDifference::code).toList());
        }
    }

    /** What the plugin says, asked once. */
    public record Answers(Keeping keeping, List<Hold> holds, List<Destination> destinations) {

        public int activeHolds() {
            return (int) holds.stream().filter(KeptHolds::stays).count();
        }

        public List<AuditObstacle> refusedHolds() {
            return holds.stream()
                    .flatMap(hold -> KeptHolds.refusal(hold).stream())
                    .map(why -> new AuditObstacle("hold-refused", why))
                    .toList();
        }

        /** What the plugin says is not carried over, and the holds that cover nothing. */
        public List<String> notCarried() {
            return Stream.concat(keeping.notCarried().stream(), KeptHolds.leftOut(holds).stream())
                    .toList();
        }
    }

    /** @throws KeeperUnavailableException when it does not run here, does not answer in time or fails */
    public Answers ask(String pluginId) {
        return new Answers(
                keepers.ask(pluginId, "chain", AuditKeeper::keeping),
                keepers.ask(pluginId, "holds", AuditKeeper::holds),
                keepers.ask(pluginId, "destinations", AuditKeeper::destinations));
    }

    /** One that joins later does no harm: it does not know the copy, and after the switch the chain is where it looks. */
    public Optional<AuditObstacle> olderReplicas() {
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

    /** @param answers null when the plugin could not be asked, or did not have to be */
    public AuditOutlook bare(
            String pluginId, AuditEffect effect, boolean running, Optional<HandOver> handOver, Answers answers) {
        List<AuditObstacle> obstacles = new ArrayList<>();
        if (effect == AuditEffect.KEEP_HOLDS) {
            olderReplicas().ifPresent(obstacles::add);
            obstacles.addAll(answers == null ? List.of() : answers.refusedHolds());
        }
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
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                answers == null ? List.of() : answers.keeping().alertChannels(),
                answers == null ? List.of() : answers.notCarried(),
                List.copyOf(obstacles),
                "");
        return pinned(outlook, List.of());
    }

    /** @param settings of each destination, in their order; empty when nothing goes on there */
    public static AuditOutlook pinned(AuditOutlook o, List<String> settings) {
        List<PinnedDestination> destinations = new ArrayList<>();
        for (int i = 0; i < o.destinations().size(); i++) {
            AuditDestinationAfter d = o.destinations().get(i);
            destinations.add(new PinnedDestination(
                    d.id().toString(),
                    d.name(),
                    d.address(),
                    d.paused(),
                    d.lost() > 0,
                    settings.isEmpty() ? null : settings.get(i)));
        }
        return copy(
                o,
                o.obstacles(),
                SeenState.key(new Pinned(
                        o.pluginId(),
                        o.effect(),
                        o.running(),
                        destinations,
                        o.replaces() != null,
                        PinnedDifferences.of(o.differences()),
                        o.gains(),
                        o.losses(),
                        o.policies(),
                        o.policiesElsewhere(),
                        o.alertChannels(),
                        o.notCarried())));
    }

    public static void requireNothingInTheWay(AuditOutlook outlook) {
        if (!outlook.obstacles().isEmpty()) {
            throw Standstill.refused(
                    outlook.obstacles().stream().map(AuditObstacle::message).collect(Collectors.joining(" ")));
        }
    }

    public static StalePreviewException stale() {
        return new StalePreviewException("What follows for the audit trail when the plugin stops was changed in the"
                + " meantime, so it was not stopped. Look at it again.");
    }

    public static AuditOutlook withObstacles(AuditOutlook o, List<AuditObstacle> obstacles) {
        return copy(o, obstacles, o.follows());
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
                o.differences(),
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
