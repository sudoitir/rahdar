package io.github.sudoitir.rahdar.kernel.audit;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What follows for the audit trail when a plugin that keeps it is disabled or uninstalled (ADR-0308): the product goes on
 * with it, or at least keeps its holds. For whatever removes a plugin; not part of the plugin API.
 */
public interface AuditSwitch {

    /** What disabling or uninstalling the plugin does. */
    enum AuditEffect {
        /** Nothing moves. The plugin can be enabled again and goes on where it stopped. */
        PAUSE,
        /** The product goes on with the chain, the destinations and the holds. The plugin cannot be enabled again. */
        SWITCH,
        /** Its holds become legal holds. Its chain and its destinations end. */
        KEEP_HOLDS
    }

    /**
     * @param paused it is not sent to until somebody turns it on
     * @param pausedBecause why; null when it goes on
     * @param waiting how many entries it does not have yet
     * @param lost how many it never gets, because they were removed before it had them
     * @param mayRepeat whether what the plugin sent last can arrive a second time as other documents
     */
    record AuditDestinationAfter(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String address,
            @Schema(requiredMode = REQUIRED) boolean paused,
            @Schema(nullable = true) String pausedBecause,
            @Schema(requiredMode = REQUIRED) long waiting,
            @Schema(requiredMode = REQUIRED) long lost,
            @Schema(requiredMode = REQUIRED) boolean mayRepeat) {}

    /** The product's own chain that the plugin's takes the place of. */
    record AuditChainReplaced(
            @Schema(requiredMode = REQUIRED) long entry,
            @Schema(requiredMode = REQUIRED) String hash) {}

    /**
     * What a verification of the plugin's chain finds. It stays in the chain, where every later verification finds it again: it
     * can be evidence.
     *
     * @param count can be higher than what a later verification finds: a record that got its outcome or was deleted while the
     *     chain was copied can be counted more than once
     * @param entry the first entry that something is wrong with
     * @param first what is wrong with that one
     * @param kinds of every kind there is the first
     */
    record AuditChainDifferences(
            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "How many findings there are. It can be higher than what a later verification finds: a"
                                    + " record that got its outcome or was deleted while the chain was copied can be"
                                    + " counted more than once.")
            long count,

            @Schema(requiredMode = REQUIRED) long entry,
            @Schema(requiredMode = REQUIRED) String first,
            @Schema(requiredMode = REQUIRED) List<AuditChainDifference> kinds) {}

    record AuditChainDifference(
            @Schema(requiredMode = REQUIRED) String code,
            @Schema(requiredMode = REQUIRED) String text) {}

    record AuditRoleGain(
            @Schema(requiredMode = REQUIRED) UUID roleId,
            @Schema(requiredMode = REQUIRED) String role,
            @Schema(requiredMode = REQUIRED) String permission,
            @Schema(requiredMode = REQUIRED) String because) {}

    /** A role or an API token whose permissions of the plugin mean nothing afterwards. */
    record AuditAccessLoss(
            @Schema(requiredMode = REQUIRED) String holder,
            @Schema(requiredMode = REQUIRED) boolean token,
            @Schema(requiredMode = REQUIRED) List<String> permissions) {}

    /**
     * @param added the operations that the policy names from then on
     * @param onlyWith the traits of which a change needs one for the policy to hold it; the new operations can have other ones
     *     than the plugin's had. Empty when it holds any
     */
    record AuditPolicyChange(
            @Schema(requiredMode = REQUIRED) UUID policyId,
            @Schema(requiredMode = REQUIRED) String policy,
            @Schema(requiredMode = REQUIRED) List<String> added,
            @Schema(requiredMode = REQUIRED) List<String> onlyWith) {}

    record AuditObstacle(
            @Schema(requiredMode = REQUIRED) String code,
            @Schema(requiredMode = REQUIRED) String message) {}

    /**
     * @param running whether the plugin could be asked. Its holds are not known when it could not
     * @param startedAt when the hand-over was started; null when it was not
     * @param chainEntries how many entries the plugin's chain has
     * @param copied how many of them are here
     * @param bytes about how much room the copy takes; null when that is not known
     * @param differences null when a verification of what was copied finds nothing wrong
     * @param activeHolds null when they are not known: then everything written until now is held
     * @param policiesElsewhere the plugin that decides about approvals, whose own policies nobody here can change
     * @param alertChannels these hear nothing about failed deliveries any more
     * @param follows stands for what follows, word for word but without what moves on by itself
     */
    record AuditOutlook(
            @Schema(requiredMode = REQUIRED) String pluginId,
            @Schema(requiredMode = REQUIRED) AuditEffect effect,
            @Schema(requiredMode = REQUIRED) boolean running,
            @Schema(nullable = true) Instant startedAt,
            @Schema(requiredMode = REQUIRED) long chainEntries,
            @Schema(requiredMode = REQUIRED) long copied,
            @Schema(nullable = true) Long bytes,
            @Schema(nullable = true) Integer activeHolds,
            @Schema(requiredMode = REQUIRED) List<AuditDestinationAfter> destinations,
            @Schema(nullable = true) AuditChainReplaced replaces,
            @Schema(nullable = true) AuditChainDifferences differences,
            @Schema(requiredMode = REQUIRED) List<AuditRoleGain> gains,
            @Schema(requiredMode = REQUIRED) List<AuditAccessLoss> losses,
            @Schema(requiredMode = REQUIRED) List<AuditPolicyChange> policies,
            @Schema(nullable = true) String policiesElsewhere,
            @Schema(requiredMode = REQUIRED) List<String> alertChannels,
            @Schema(requiredMode = REQUIRED) List<String> notCarried,
            @Schema(requiredMode = REQUIRED) List<AuditObstacle> obstacles,
            @Schema(requiredMode = REQUIRED) String follows) {

        /** Everything but a pause is for good. */
        @JsonProperty
        @Schema(requiredMode = REQUIRED)
        public boolean needsConfirmation() {
            return effect != AuditEffect.PAUSE;
        }
    }

    /** What follows when these plugins stop; empty when it is not about the audit trail. */
    Optional<AuditOutlook> outlook(Set<String> leaving, boolean uninstall);

    /** {@link AuditOutlook#follows} now, for a request to carry; null when it is not about the audit trail. */
    String follows(Set<String> leaving, boolean uninstall);

    /**
     * Refuses when something is in the way, when what follows is not what was {@code seen}, and when it is for good and was
     * not {@code accepted}.
     */
    void requireReady(Set<String> leaving, boolean uninstall, boolean accepted, String seen);

    /** {@link #requireReady}, and then stops the plugin that hands over, until {@link Taking#close}. */
    Taking begin(Set<String> leaving, boolean uninstall, boolean accepted, String seen);

    /** One switch. */
    interface Taking extends AutoCloseable {

        /** Inside the transaction that disables or uninstalls this plugin, before its first write. */
        void takeOver(String pluginId);

        /** Lets the plugin go on when the transaction did not commit, and records how it ended. */
        @Override
        void close();
    }

    /** Refuses to start a plugin whose chain the product goes on with: two chains would give out the same numbers. */
    void requireMayStart(String pluginId);
}
