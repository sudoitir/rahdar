package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Chain;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditKeepers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditOutlooks;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditOutlooks.Answers;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeeperUnavailableException;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeptHolds;
import io.github.sudoitir.rahdar.kernel.auditfeed.Standstill;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Starting and giving up a hand-over (ADR-0308). Neither is held for approval: starting only keeps more, and giving up leaves
 * the plugin and every hold as they are. The switch is disabling the plugin, which is.
 */
@Service
@RequiredArgsConstructor
public class HandOverAdministration {

    private static final String MAY = AuditChain.MAY
            + " and @perm.can(T(io.github.sudoitir.rahdar.feature.auditexport.AuditExportPermissions).FORWARD)"
            + " and @perm.can(T(io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions).HOLD)";

    private static final String TARGET_TYPE = "PLUGIN";

    private final AuditHandOvers handOvers;
    private final AuditKeepers keepers;
    private final KeeperOutlooks outlooks;
    private final AuditOutlooks parts;
    private final KeptHolds holds;
    private final IncomingChain incoming;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;
    private final Clock clock;

    /**
     * @param doneAt when the product went on with it; null before
     * @param outlook what follows when the plugin is disabled; null once it is done, and while the plugin does not run here
     */
    public record Standing(String pluginId, Instant startedAt, Instant doneAt, AuditOutlook outlook) {}

    /** The plugins that can hand over, are doing it, or have done it. */
    @PreAuthorize(MAY)
    public List<Standing> list() {
        return Stream.concat(
                        keepers.running().stream(), handOvers.all().stream().map(HandOver::pluginId))
                .distinct()
                .sorted()
                .map(this::standing)
                .toList();
    }

    private Standing standing(String pluginId) {
        Optional<HandOver> handOver = handOvers.find(pluginId);
        boolean done = handOver.filter(HandOver::done).isPresent();
        return new Standing(
                pluginId,
                handOver.map(HandOver::startedAt).orElse(null),
                handOver.map(HandOver::doneAt).orElse(null),
                done || !keepers.isRunning(pluginId) ? null : outlooks.switching(pluginId, handOver));
    }

    /** From now on its holds are kept here too, and its chain is copied. The plugin goes on as before. */
    @PreAuthorize(MAY)
    public Standing start(String pluginId) {
        if (!keepers.isRunning(pluginId)) {
            throw new NotFoundException("Plugin that hands audit records over", pluginId);
        }
        if (handOvers.find(pluginId).isPresent()) {
            return standing(pluginId);
        }
        AuditOutlooks.requireNothingInTheWay(outlooks.switching(pluginId, Optional.empty()));
        Answers answers;
        try {
            answers = parts.ask(pluginId);
        } catch (KeeperUnavailableException e) {
            throw Standstill.refused(e.getMessage());
        }
        Chain chain = answers.keeping().chain();
        AuditEvent event = begin("START_AUDIT_HAND_OVER", pluginId, Map.of("holds", answers.activeHolds()));
        run(event, pluginId, () -> {
            // First, because its lock lets only one hand-over start at a time.
            holds.keep(pluginId, answers.holds());
            if (handOvers.all().stream()
                    .anyMatch(other -> !other.done() || other.pluginId().equals(pluginId))) {
                throw Standstill.refused("A hand-over was started meanwhile. Only one can run at a time.");
            }
            incoming.clear();
            handOvers.start(
                    pluginId,
                    clock.instant().truncatedTo(ChronoUnit.MICROS),
                    actors.resolve().displayName(),
                    chain.firstSeq(),
                    chain.boundaryHash(),
                    chain.purged());
        });
        return standing(pluginId);
    }

    /** Deletes the copy. The holds that were kept stay until somebody releases each of them. */
    @PreAuthorize(MAY)
    public void giveUp(String pluginId) {
        if (handOvers.find(pluginId).filter(h -> !h.done()).isEmpty()) {
            throw new NotFoundException("Hand-over of audit records by plugin", pluginId);
        }
        AuditEvent event = begin("GIVE_UP_AUDIT_HAND_OVER", pluginId, Map.of());
        run(event, pluginId, () -> {
            handOvers
                    .lock(pluginId)
                    .filter(h -> !h.done())
                    .orElseThrow(() -> new NotFoundException("Hand-over of audit records by plugin", pluginId));
            handOvers.delete(pluginId);
            incoming.clear();
        });
    }

    private void run(AuditEvent event, String pluginId, Runnable change) {
        try {
            changes.run(event, () -> {
                change.run();
                return pluginId;
            });
        } catch (DataAccessException e) {
            throw Standstill.worded(pluginId, e);
        }
    }

    private AuditEvent begin(String action, String pluginId, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, TARGET_TYPE, pluginId, null, null, params, false);
    }
}
