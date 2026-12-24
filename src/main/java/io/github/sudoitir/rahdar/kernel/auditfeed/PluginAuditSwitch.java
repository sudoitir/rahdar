package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Hold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Stopped;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.Standstill.Work;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Decides what follows when a plugin that keeps the audit trail stops (ADR-0308). Keeping its holds is done here, so that no
 * installation can be without it; going on with its chain is for the {@link AuditTakeover}.
 */
@Component
@RequiredArgsConstructor
class PluginAuditSwitch implements AuditSwitch {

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

    private final AuditHandOvers handOvers;
    private final AuditReceivers receivers;
    private final AuditKeepers keepers;
    private final AuditOutlooks outlooks;
    private final KeptHolds holds;
    private final Standstill standstill;
    private final ObjectProvider<AuditTakeover> takeovers;
    private final AuditService audit;
    private final ActorResolver actors;
    private final Clock clock;

    // ---- what follows --------------------------------------------------------------------------------

    @Override
    public Optional<AuditOutlook> outlook(Set<String> leaving, boolean uninstall) {
        // Plugins that depend on the one that is uninstalled are only disabled.
        String asked = leaving.stream().findFirst().orElse(null);
        List<AuditOutlook> found = leaving.stream()
                .flatMap(id -> whenStopped(id, uninstall && id.equals(asked), leaving).stream())
                .toList();
        List<AuditOutlook> lasting =
                found.stream().filter(AuditOutlook::needsConfirmation).toList();
        if (lasting.isEmpty()) {
            return found.stream().findFirst();
        }
        if (lasting.size() == 1) {
            return Optional.of(lasting.getFirst());
        }
        return Optional.of(AuditOutlooks.withObstacles(
                lasting.getFirst(),
                List.of(new AuditObstacle(
                        "several-plugins",
                        "Several of these plugins keep audit records. Stop one after the other: "
                                + lasting.stream().map(AuditOutlook::pluginId).collect(Collectors.joining(", "))))));
    }

    private Optional<AuditOutlook> whenStopped(String pluginId, boolean uninstall, Set<String> leaving) {
        Optional<HandOver> handOver = handOvers.find(pluginId);
        if (handOver.filter(HandOver::done).isPresent()) {
            return Optional.empty();
        }
        boolean running = keepers.isRunning(pluginId);
        AuditTakeover takeover = takeovers.getIfAvailable();
        if (running && handOver.isPresent() && takeover != null) {
            return Optional.of(takeover.outlook(pluginId, handOver.get(), leaving));
        }
        if (!uninstall) {
            return running || handOver.isPresent()
                    ? Optional.of(outlooks.bare(pluginId, AuditEffect.PAUSE, running, handOver, null))
                    : Optional.empty();
        }
        if (running) {
            return Optional.of(ending(pluginId, handOver));
        }
        // One that runs here and cannot hand over ends its holds, as it always did. One that does not run here,
        // whatever its
        // status says, cannot say what it holds.
        boolean mayHold = receivers.hold(pluginId) == null && handOvers.mayHoldRecords(pluginId);
        return mayHold || handOver.isPresent()
                ? Optional.of(outlooks.bare(pluginId, AuditEffect.KEEP_HOLDS, false, handOver, null))
                : Optional.empty();
    }

    private AuditOutlook ending(String pluginId, Optional<HandOver> handOver) {
        try {
            return outlooks.bare(pluginId, AuditEffect.KEEP_HOLDS, true, handOver, outlooks.ask(pluginId));
        } catch (KeeperUnavailableException _) {
            return outlooks.bare(pluginId, AuditEffect.KEEP_HOLDS, false, handOver, null);
        }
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
            throw AuditOutlooks.stale();
        }
        now.ifPresent(outlook -> {
            AuditOutlooks.requireNothingInTheWay(outlook);
            if (outlook.needsConfirmation() && !accepted) {
                throw new ConflictException(
                        AuditFeedProblems.AUDIT_HAND_OVER_UNCONFIRMED,
                        "Stopping the plugin \"" + outlook.pluginId() + "\" "
                                + (outlook.effect() == AuditEffect.SWITCH
                                        ? "moves its audit records, and it cannot be enabled again."
                                        : "ends its audit chain and its destinations. Its holds are kept.")
                                + " Send acceptAudit=true to accept that.");
            }
        });
        return now;
    }

    // ---- what is done --------------------------------------------------------------------------------

    @Override
    public Taking begin(Set<String> leaving, boolean uninstall, boolean accepted, String seen) {
        AuditOutlook outlook = ready(leaving, uninstall, accepted, seen).orElse(null);
        if (outlook == null) {
            return NOTHING;
        }
        return switch (outlook.effect()) {
            case PAUSE -> NOTHING;
            case KEEP_HOLDS -> keepingHolds(outlook);
            case SWITCH -> takeovers.getObject().begin(outlook, leaving);
        };
    }

    private Taking keepingHolds(AuditOutlook outlook) {
        String pluginId = outlook.pluginId();
        AuditEvent event = audit.begin(
                actors.resolve(),
                "KEEP_PLUGIN_AUDIT_HOLDS",
                "PLUGIN",
                pluginId,
                null,
                null,
                Map.of("known", outlook.running(), "notCarried", outlook.notCarried()),
                false);
        if (!outlook.running()) {
            return standstill.taking(
                    standstill.absent(pluginId),
                    event,
                    keeping(pluginId, () -> holds.keepEverything(pluginId, actors.resolve(), now())));
        }
        Standstill.Plugin plugin = standstill.stop(pluginId, event);
        try {
            List<Hold> last = plugin.ask("holds", Stopped::holds);
            // Before anything is disabled.
            for (Hold hold : last) {
                KeptHolds.refusal(hold).ifPresent(why -> {
                    throw Standstill.refused(why);
                });
            }
            return standstill.taking(plugin, event, keeping(pluginId, () -> holds.keep(pluginId, last)));
        } catch (RuntimeException e) {
            throw standstill.failed(plugin, event, e);
        }
    }

    private Work keeping(String pluginId, Runnable keep) {
        return new Work(
                () -> {
                    keep.run();
                    giveUp(pluginId);
                },
                () -> !handOvers.isInstalled(pluginId),
                () -> null);
    }

    private void giveUp(String pluginId) {
        if (handOvers.lock(pluginId).isPresent()) {
            handOvers.delete(pluginId);
            takeovers.ifAvailable(AuditTakeover::givenUp);
        }
    }

    @Override
    public void requireMayStart(String pluginId) {
        if (handOvers.find(pluginId).filter(HandOver::done).isPresent()) {
            throw new ConflictException(
                    AuditFeedProblems.AUDIT_HANDED_OVER,
                    "The audit chain of the plugin \"" + pluginId
                            + "\" goes on without it. Started again, it would give"
                            + " out the same numbers a second time. Purge its data first.");
        }
    }

    /** As the database keeps it. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
