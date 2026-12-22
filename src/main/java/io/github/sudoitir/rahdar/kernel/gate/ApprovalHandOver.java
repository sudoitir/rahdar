package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * How the plugin that is the enabled approval provider hands its policies to the built-in ones (ADR-0301). Inject it into
 * a plugin bean; it is bound to the plugin, and refuses one that is not the enabled provider. Handing over changes nothing
 * while the plugin is enabled: the policies wait, and decide from the moment an administrator disables or uninstalls it.
 *
 * <p>Call {@link #stage} again whenever a policy changes, and once after an update: what is there already is left alone, so
 * calling it often costs little. Call it from a request or a job and not while the plugin starts, because during an update
 * the permissions of the previous version still count.
 *
 * <p>Notification routes can come along ({@link Policies#noticeRoutes}). Rahdar tells their channels from the moment the
 * plugin is disabled, and until then the plugin goes on doing it: what it queues after it was disabled is dropped, and what it had not queued yet is lost.
 */
@PluginApi
public interface ApprovalHandOver {

    /** What {@link #stage} would do, without doing it. */
    Result preview(Policies policies);

    /**
     * Stores the policies for the moment the plugin is disabled, and gives every role that holds one of the plugin's two
     * permissions the built-in one that corresponds to it.
     *
     * @return what happened to each policy; nothing was stored when {@link Result#stored} is false, because one of them
     *     could not be taken and {@link Policies#leaveOutInvalid} was not set
     * @throws RuntimeException when the plugin is not the enabled provider, or {@link Policies#managePermission} is not
     *     one it declares for the whole installation
     */
    Result stage(Policies policies);

    /** Forgets what was handed over and takes back the permissions that were given for it. */
    void withdraw();

    /**
     * @param operationTypes the plugin's own operation types as policies name them, exact or {@code prefix*}, and what each
     *     is called here; a type that is not listed stays as it is
     * @param managePermission the plugin's permission whose holders manage policies, or {@code null} when nobody but an
     *     administrator should manage them here. The one of its approvers is known from {@code plugin.json}
     * @param leaveOutInvalid take the other policies when one cannot be taken. Disabling the plugin then asks for an
     *     explicit confirmation, because what that one held runs unheld
     * @param noticeRoutes every route there is, which replaces those handed over before and not changed here since; {@code null} says nothing about
     *     routes and leaves them. One that cannot be taken holds nothing back
     */
    @PluginApi
    record Policies(
            List<Policy> policies,
            Map<String, String> operationTypes,
            String managePermission,
            boolean leaveOutInvalid,
            List<NoticeRoute> noticeRoutes) {

        public Policies {
            policies = policies == null ? List.of() : List.copyOf(policies);
            operationTypes = operationTypes == null ? Map.of() : Map.copyOf(operationTypes);
            noticeRoutes = noticeRoutes == null ? null : List.copyOf(noticeRoutes);
        }

        /** Without a word about notification routes. */
        public Policies(
                List<Policy> policies,
                Map<String, String> operationTypes,
                String managePermission,
                boolean leaveOutInvalid) {
            this(policies, operationTypes, managePermission, leaveOutInvalid, null);
        }
    }

    /**
     * What one notification channel is told about approval requests.
     *
     * @param channelId as {@code NotificationChannels} lists it
     * @param events any but {@code VOTE_REFUSED} and {@code EXECUTING}, which nobody is told about
     * @param minimal only that there is a request and what became of it, with a link, and nothing about what it is
     * @param environmentIds only about clusters in these environments; empty means any
     * @param clusterIds only about these clusters; empty means any. Both have to match when both are set
     */
    @PluginApi
    record NoticeRoute(
            UUID channelId,
            List<HeldEvent.Kind> events,
            boolean minimal,
            List<UUID> environmentIds,
            List<UUID> clusterIds) {

        public NoticeRoute {
            events = present(events);
            environmentIds = present(environmentIds);
            clusterIds = present(clusterIds);
        }

        private static <T> List<T> present(List<T> values) {
            return values == null
                    ? List.of()
                    : values.stream().filter(Objects::nonNull).toList();
        }
    }

    /** A policy under the id it keeps, with every version there is of it; the newest one is the policy. */
    @PluginApi
    record Policy(UUID id, List<Version> versions) {

        public Policy {
            versions = versions == null ? List.of() : List.copyOf(versions);
        }
    }

    /**
     * One version, as it was written.
     *
     * @param deleted whether this version is the policy's deletion; the rest then says what it said until then
     * @param changedById who wrote it, or {@code null} when that account is not known here
     * @param types exact operation types, or {@code prefix*}; empty means any
     * @param minCount the least number of messages or records; a change that counts something else, or does not know its
     *     size, is covered whatever this says
     */
    @PluginApi
    record Version(
            int version,
            boolean deleted,
            Instant changedAt,
            UUID changedById,
            String changedBy,
            String name,
            List<String> types,
            List<Trait> traits,
            List<UUID> environmentIds,
            List<UUID> clusterIds,
            long minCount,
            int ttlSeconds,
            int tolerancePct,
            boolean mfaRequired) {}

    /** What becomes of a policy that is handed over. */
    @PluginApi
    enum HandOverOutcome {
        /** It was not here. */
        NEW,
        /** It was here and gets newer versions. */
        EXTENDED,
        /** Everything about it is here. */
        UNCHANGED,
        /** A newer version is here, and that one will decide. */
        NEWER_HERE,
        /** It cannot be taken; {@link PolicyResult#reason} says why. */
        LEFT_OUT
    }

    /**
     * @param version the version that will decide, or for a policy left out the newest one offered
     * @param added how many versions are new here
     * @param reason why it is left out, else {@code null}
     */
    @PluginApi
    record PolicyResult(UUID id, String name, int version, HandOverOutcome outcome, int added, String reason) {}

    /**
     * A role that gets a built-in permission because it holds the plugin's. Whoever has the role gets it where they have
     * the role, so nobody can do more than before.
     *
     * @param users how many users are granted the role directly
     */
    @PluginApi
    record RoleGrant(UUID roleId, String role, String heldPermission, String permission, int users) {}

    /** What becomes of a notification route that is handed over. */
    @PluginApi
    enum RouteOutcome {
        /** The channel had none. */
        NEW,
        /** It replaces what was handed over for the channel before. */
        CHANGED,
        UNCHANGED,
        /** It was handed over before, is not among these, and is forgotten. */
        REMOVED,
        /** Somebody made or changed the channel's route here, and that one stays. */
        KEPT_HERE,
        /** It cannot be taken; {@link RouteResult#reason} says why. */
        LEFT_OUT
    }

    /**
     * @param channel the channel's name, or {@code null} when there is no such channel
     * @param reason why it is left out or not used, else {@code null}
     */
    @PluginApi
    record RouteResult(UUID channelId, String channel, RouteOutcome outcome, String reason) {}

    /**
     * Why the plugin cannot be disabled or uninstalled now.
     *
     * @param code names the reason and does not change, such as {@code approver-quorum}
     * @param message a sentence for an administrator
     */
    @PluginApi
    record SwitchObstacle(String code, String message) {}

    /**
     * @param grants what roles get by this call
     * @param given every permission that roles got for the hand-over so far and still have, this call included when it stored
     *     something
     * @param noticeRoutes what happened to each route; empty when nothing was said about routes
     * @param obstacles what is in the way of disabling the plugin, as things are stored once the call returns; a preview
     *     stores nothing. {@code GET /api/v1/admin/plugins/{id}/removal} says the same. Whoever may approve can change at any
     *     time, so ask again before relying on it
     */
    @PluginApi
    record Result(
            boolean stored,
            List<PolicyResult> policies,
            List<RoleGrant> grants,
            List<RoleGrant> given,
            List<RouteResult> noticeRoutes,
            List<SwitchObstacle> obstacles) {

        public Result {
            policies = List.copyOf(policies);
            grants = List.copyOf(grants);
            given = List.copyOf(given);
            noticeRoutes = List.copyOf(noticeRoutes);
            obstacles = List.copyOf(obstacles);
        }
    }
}
