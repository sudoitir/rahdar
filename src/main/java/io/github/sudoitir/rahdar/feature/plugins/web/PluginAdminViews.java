package io.github.sudoitir.rahdar.feature.plugins.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch.Outlook;
import io.github.sudoitir.rahdar.kernel.plugin.PluginLicenseStore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The plugin administration API's shapes (ADR-0099, ADR-0103). */
public final class PluginAdminViews {

    private PluginAdminViews() {}

    /**
     * @param cannotInstall why this caller cannot install, update or remove plugins; absent when they can
     * @param safeModeReason present only in safe mode, when no plugin was started
     */
    public record PluginsView(
            @Schema(requiredMode = REQUIRED) boolean canInstall,
            @Schema(nullable = true) PluginProblemReasonView cannotInstall,
            @Schema(requiredMode = REQUIRED) boolean uploadEnabled,
            @Schema(requiredMode = REQUIRED) boolean safeMode,
            @Schema(nullable = true) String safeModeReason,
            @Schema(requiredMode = REQUIRED) PluginBudgetView budget,
            @Schema(requiredMode = REQUIRED) RahdarRestartView restart,
            @Schema(requiredMode = REQUIRED) List<PluginView> plugins) {}

    /**
     * Whether and how Rahdar can be restarted for its plugins (ADR-0104).
     *
     * @param supervised Rahdar can restart itself: something starts it again after it exits
     * @param needed a plugin waits for a restart, or a stopped one did not free its memory
     * @param restarting a restart is under way; reconnect once {@code /actuator/health} answers
     * @param allowedAt a manual restart is refused until then, so soon after the last start
     * @param command what to run instead, when Rahdar cannot restart itself
     * @param unreleased plugin versions that were stopped but are still in memory
     */
    public record RahdarRestartView(
            @Schema(requiredMode = REQUIRED) boolean supervised,
            @Schema(requiredMode = REQUIRED) boolean needed,
            @Schema(requiredMode = REQUIRED) boolean restarting,
            @Schema(nullable = true) Instant allowedAt,
            @Schema(requiredMode = REQUIRED) String command,
            @Schema(requiredMode = REQUIRED) List<String> unreleased) {}

    /** A refusal as a stable slug the UI can branch on, and a sentence it can show. */
    public record PluginProblemReasonView(
            @Schema(requiredMode = REQUIRED) String code,
            @Schema(requiredMode = REQUIRED) String message) {}

    /**
     * Database connections: {@code inUse} is 10 for Rahdar plus {@code perPlugin} for each active
     * plugin; activation is refused past {@code limit}, 80% of Postgres' {@code max_connections}.
     */
    public record PluginBudgetView(
            @Schema(requiredMode = REQUIRED) int maxConnections,
            @Schema(requiredMode = REQUIRED) int inUse,
            @Schema(requiredMode = REQUIRED) int limit,
            @Schema(requiredMode = REQUIRED) int perPlugin) {}

    /**
     * @param status {@code activating}, {@code active}, {@code disabled}, {@code failed},
     *     {@code incompatible}, {@code needs_restart} or {@code uninstalled}
     * @param progress the activation step in flight, while {@code activating}
     * @param stuck the running version did not close cleanly; a restart frees what it holds
     * @param iconUrl present while active; the icon may still be absent, so fall back on error
     * @param dependants active plugins that require this one
     * @param signerFingerprint who signed the installed jar; absent when it was unsigned
     * @param verified the signer is a trusted key right now; removing the key clears it
     * @param license the plugin's license; absent when the plugin does not declare that it needs one
     */
    public record PluginView(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String version,
            @Schema(requiredMode = REQUIRED) String status,
            @Schema(nullable = true) String failure,
            @Schema(nullable = true) String progress,
            @Schema(nullable = true) Instant stepStartedAt,
            @Schema(requiredMode = REQUIRED) Instant installedAt,
            @Schema(nullable = true) Instant activatedAt,
            @Schema(nullable = true) String installedBy,
            @Schema(requiredMode = REQUIRED) String sha256,
            @Schema(requiredMode = REQUIRED) boolean rollbackAvailable,
            @Schema(requiredMode = REQUIRED) boolean stuck,
            @Schema(nullable = true) String iconUrl,
            @Schema(requiredMode = REQUIRED) List<String> dependants,
            @Schema(nullable = true) String signerFingerprint,
            @Schema(nullable = true) String signerSubject,
            @Schema(requiredMode = REQUIRED) boolean verified,
            @Schema(nullable = true) PluginLicenseView license,
            @Schema(requiredMode = REQUIRED) PluginInfoView info) {}

    /**
     * A plugin's license as administrators see it; never the file itself.
     *
     * @param state {@code MISSING}: none uploaded; {@code UNCHECKED}: uploaded, the plugin has not said what
     *     it makes of it yet; {@code EXPIRING}: valid and expires within 30 days; the others are what the
     *     plugin reported
     * @param expiresAt when the plugin says the license stops being valid
     * @param licensee who the plugin says it was issued to
     * @param detail what the plugin says about it, for example why it is invalid
     * @param uploadedAt absent while {@code MISSING}
     * @param reportedAt when the plugin last judged this file; absent while {@code UNCHECKED}
     */
    public record PluginLicenseView(
            @Schema(requiredMode = REQUIRED) PluginLicenseStore.State state,
            @Schema(nullable = true) Instant expiresAt,
            @Schema(nullable = true) String licensee,
            @Schema(nullable = true) String detail,
            @Schema(nullable = true) Instant uploadedAt,
            @Schema(nullable = true) String uploadedBy,
            @Schema(nullable = true) Instant reportedAt) {}

    /** What a plugin says about itself, from its descriptor. */
    public record PluginInfoView(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String title,
            @Schema(nullable = true) String description,
            @Schema(requiredMode = REQUIRED) PluginVendorView vendor,
            @Schema(nullable = true) String license,
            @Schema(nullable = true) String changeNotes,
            @Schema(requiredMode = REQUIRED) String since,
            @Schema(nullable = true) String until,
            @Schema(requiredMode = REQUIRED) boolean restartToActivate,
            @Schema(nullable = true) String updateUrl,
            @Schema(requiredMode = REQUIRED) List<String> requires,
            @Schema(requiredMode = REQUIRED) boolean requiresLicense,
            @Schema(requiredMode = REQUIRED) PluginContributionsView contributions) {}

    public record PluginVendorView(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String url,
            @Schema(nullable = true) String email) {}

    public record PluginContributionsView(
            @Schema(requiredMode = REQUIRED) boolean ui,
            @Schema(requiredMode = REQUIRED) List<PluginPermissionView> permissions,
            @Schema(requiredMode = REQUIRED) List<String> settingKeys,
            @Schema(requiredMode = REQUIRED) List<String> streamTopics,
            @Schema(requiredMode = REQUIRED) List<PluginMcpToolView> mcpTools,
            @Schema(requiredMode = REQUIRED) List<PluginIdentityProviderView> identityProviders,
            @Schema(requiredMode = REQUIRED) boolean auditReceive,
            @Schema(requiredMode = REQUIRED) boolean auditRetentionHold) {}

    /** A sign-in the plugin offers, which makes the plugin receive the passwords typed for it. */
    public record PluginIdentityProviderView(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String label) {}

    public record PluginPermissionView(
            @Schema(requiredMode = REQUIRED) String action,
            @Schema(nullable = true) String description) {}

    /** @param posture {@code read} or {@code write} */
    public record PluginMcpToolView(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String posture,
            @Schema(nullable = true) String description) {}

    /** A validated, stored upload, and what activating it would do. Nothing is installed yet. */
    public record PluginUploadView(
            @Schema(requiredMode = REQUIRED) String sha256,
            @Schema(requiredMode = REQUIRED) PluginPlanView plan,
            @Schema(requiredMode = REQUIRED) List<PluginViolationView> warnings) {}

    /**
     * What an activation will do, shown before it is confirmed (design.md §5, §6).
     *
     * @param fromVersion absent for a fresh install
     * @param activationClass {@code INSTANT}: no downtime; {@code BRIEF_MAINTENANCE}: this plugin
     *     answers 503 for seconds while its database changes; {@code RESTART}: Rahdar must restart
     * @param reversible every pending database change carries a rollback
     * @param missingRequires required plugins or features that are not active; activation is refused
     * @param acknowledgements why activation needs {@code acknowledge=true}: {@code permissions-added},
     *     {@code signer-changed}, {@code unverified} or {@code signin-added}; activating without it answers 409
     */
    public record PluginPlanView(
            @Schema(requiredMode = REQUIRED) String pluginId,
            @Schema(nullable = true) String fromVersion,
            @Schema(requiredMode = REQUIRED) String toVersion,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"INSTANT", "BRIEF_MAINTENANCE", "RESTART"})
            String activationClass,

            @Schema(requiredMode = REQUIRED) List<PluginChangesetView> pendingChangesets,
            @Schema(requiredMode = REQUIRED) String updateSql,
            @Schema(requiredMode = REQUIRED) boolean reversible,
            @Schema(requiredMode = REQUIRED) PluginDiffView diff,
            @Schema(requiredMode = REQUIRED) Map<String, Integer> rolesLosingPermission,
            @Schema(requiredMode = REQUIRED) boolean compatible,
            @Schema(requiredMode = REQUIRED) List<String> missingRequires,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "NONE; AUTOMATIC: Rahdar restarts itself once confirmed; MANUAL: restart it yourself.",
                    allowableValues = {"NONE", "AUTOMATIC", "MANUAL"})
            String restart,

            @Schema(requiredMode = REQUIRED) PluginTrustView trust,
            @Schema(requiredMode = REQUIRED) List<String> acknowledgements,
            @Schema(requiredMode = REQUIRED) PluginInfoView info) {}

    /**
     * Who signed the jar and whether that may run (design.md §5).
     *
     * @param fingerprint the jar's signer; absent when unsigned
     * @param keyName the trusted key's name, present only when {@code TRUSTED}
     * @param previousFingerprint the installed version's signer, when it had one
     * @param allowed {@code TRUSTED}, or the unverified allowance is on
     */
    public record PluginTrustView(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"TRUSTED", "UNTRUSTED", "UNSIGNED"})
            String status,

            @Schema(nullable = true) String fingerprint,
            @Schema(nullable = true) String subject,
            @Schema(nullable = true) String keyName,
            @Schema(nullable = true) String previousFingerprint,
            @Schema(requiredMode = REQUIRED) boolean signerChanged,
            @Schema(requiredMode = REQUIRED) boolean allowed) {}

    /** @param source {@code CONFIGURATION} when {@code rahdar.plugins.trusted-keys} pins it, so the API cannot remove it */
    public record TrustedKeyView(
            @Schema(requiredMode = REQUIRED) String fingerprint,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String subject,
            @Schema(requiredMode = REQUIRED) Instant addedAt,
            @Schema(requiredMode = REQUIRED) String addedBy,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"ADMIN", "CONFIGURATION"})
            String source) {}

    /** @param signedPlugins fingerprint to the ids of the installed plugins that carry it */
    public record TrustedKeysView(
            @Schema(requiredMode = REQUIRED) List<TrustedKeyView> keys,
            @Schema(requiredMode = REQUIRED) boolean allowUnverified,
            @Schema(requiredMode = REQUIRED) Map<String, List<String>> signedPlugins) {}

    /** Exactly one of {@code upload} (a pending upload's sha256, whose signer is trusted) and {@code pem}. */
    public record AddKeyRequest(
            @NotBlank @Size(max = 100) String name,

            @Schema(nullable = true) @Size(max = 64) String upload,

            @Schema(nullable = true) @Size(max = 8192) String pem) {}

    public record TrustPolicyRequest(
            @Schema(requiredMode = REQUIRED) boolean allowUnverified) {}

    public record PluginChangesetView(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String author,
            @Schema(requiredMode = REQUIRED) boolean reversible) {}

    /** Compared with the installed version; every list is empty for a fresh install. */
    public record PluginDiffView(
            @Schema(requiredMode = REQUIRED) List<String> permissionsAdded,
            @Schema(requiredMode = REQUIRED) List<String> permissionsRemoved,
            @Schema(requiredMode = REQUIRED) List<String> settingKeysAdded,
            @Schema(requiredMode = REQUIRED) List<String> settingKeysRemoved,
            @Schema(requiredMode = REQUIRED) List<String> streamTopicsAdded,
            @Schema(requiredMode = REQUIRED) List<String> streamTopicsRemoved,
            @Schema(requiredMode = REQUIRED) List<String> mcpToolsAdded,
            @Schema(requiredMode = REQUIRED) List<String> mcpToolsRemoved,
            @Schema(requiredMode = REQUIRED) List<String> identityProvidersAdded,
            @Schema(requiredMode = REQUIRED) List<String> identityProvidersRemoved,
            @Schema(requiredMode = REQUIRED) List<String> auditAdded,
            @Schema(requiredMode = REQUIRED) List<String> auditRemoved,
            @Schema(requiredMode = REQUIRED) List<String> clusterKindsAdded,
            @Schema(requiredMode = REQUIRED) List<String> clusterKindsRemoved) {}

    /** @param fix what the plugin's author must change; empty when there is nothing to change */
    public record PluginViolationView(
            @Schema(requiredMode = REQUIRED) String code,
            @Schema(requiredMode = REQUIRED) String message,
            @Schema(requiredMode = REQUIRED) String fix,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"ERROR", "WARNING"})
            String severity) {}

    /**
     * @param approvals what follows for approvals; null when the plugin does not decide about them
     * @param audit what follows for the audit trail; null when the plugin keeps none of it
     */
    public record PluginRemovalView(
            @Schema(nullable = true) PluginApprovalsView approvals,
            @Schema(nullable = true) AuditOutlook audit) {

        static PluginRemovalView of(Optional<Outlook> outlook, Optional<AuditOutlook> audit) {
            return new PluginRemovalView(outlook.map(PluginApprovalsView::of).orElse(null), audit.orElse(null));
        }
    }

    /**
     * @param holdsNow whether the plugin holds anything now; true when it cannot say
     * @param needsConfirmation something that is held now would run unheld, so {@code acceptUnheld=true} is needed
     * @param obstacles why the plugin cannot be stopped now; break-glass passes them by
     * @param given permissions that roles got when the policies were handed over
     * @param grants permissions that roles get when the plugin stops, because they hold the plugin's
     * @param takenBack permissions that roles got and lose then, because they lost the plugin's
     * @param handedOverAt when the plugin last handed over since it decides; absent when it did not. What it changed after
     *     that is not known
     * @param noticeRoutes the channels that are told about requests afterwards, as the plugin handed them over
     */
    public record PluginApprovalsView(
            @Schema(requiredMode = REQUIRED) String pluginId,
            @Schema(requiredMode = REQUIRED) boolean holdsNow,
            @Schema(requiredMode = REQUIRED) boolean needsConfirmation,
            @Schema(requiredMode = REQUIRED) List<PolicyTakingOverView> policies,
            @Schema(requiredMode = REQUIRED) List<PolicyNotTakenView> notTaken,
            @Schema(requiredMode = REQUIRED) List<PluginRoleGrantView> given,
            @Schema(requiredMode = REQUIRED) List<PluginRoleGrantView> grants,
            @Schema(requiredMode = REQUIRED) List<PluginRoleGrantView> takenBack,
            @Schema(requiredMode = REQUIRED) List<CancelledRequestView> openRequests,
            @Schema(requiredMode = REQUIRED) List<PluginProblemReasonView> obstacles,
            @Schema(nullable = true) Instant handedOverAt,
            @Schema(nullable = true) String handedOverBy,
            @Schema(requiredMode = REQUIRED) List<NoticeRouteTakingOverView> noticeRoutes) {

        static PluginApprovalsView of(Outlook outlook) {
            return new PluginApprovalsView(
                    outlook.pluginId(),
                    outlook.holdsNow(),
                    outlook.needsConfirmation(),
                    outlook.policies().stream()
                            .map(p -> new PolicyTakingOverView(p.id(), p.name(), p.version(), p.says()))
                            .toList(),
                    outlook.notTaken().stream()
                            .map(p -> new PolicyNotTakenView(p.id(), p.name(), p.reason()))
                            .toList(),
                    roles(outlook.given()),
                    roles(outlook.grants()),
                    roles(outlook.takenBack()),
                    outlook.openRequests().stream()
                            .map(r -> new CancelledRequestView(
                                    r.id(), r.type(), r.summary(), r.requester().username(), r.requestedAt()))
                            .toList(),
                    outlook.obstacles().stream()
                            .map(o -> new PluginProblemReasonView(o.type().slug(), o.detail()))
                            .toList(),
                    outlook.handedOverAt(),
                    outlook.handedOverBy(),
                    outlook.noticeRoutes().stream()
                            .map(r -> new NoticeRouteTakingOverView(r.route().channelId(), r.channel(), r.says()))
                            .toList());
        }

        private static List<PluginRoleGrantView> roles(List<RoleGrant> grants) {
            return grants.stream()
                    .map(g -> new PluginRoleGrantView(g.roleId(), g.role(), g.permission()))
                    .toList();
        }
    }

    /** A policy that decides afterwards, and what it says in one line. */
    public record PolicyTakingOverView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) int version,
            @Schema(requiredMode = REQUIRED) String says) {}

    /** A policy of the plugin that could not be taken; what it holds runs without it. */
    public record PolicyNotTakenView(
            @Schema(nullable = true) UUID id,
            @Schema(nullable = true) String name,
            @Schema(requiredMode = REQUIRED) String reason) {}

    /** A channel that is told about approval requests afterwards, and what it is told in one line. */
    public record NoticeRouteTakingOverView(
            @Schema(requiredMode = REQUIRED) UUID channelId,
            @Schema(requiredMode = REQUIRED) String channel,
            @Schema(requiredMode = REQUIRED) String says) {}

    /** A permission of a role that changes with the hand-over. */
    public record PluginRoleGrantView(
            @Schema(requiredMode = REQUIRED) UUID roleId,
            @Schema(requiredMode = REQUIRED) String role,
            @Schema(requiredMode = REQUIRED) String permission) {}

    /** A request that nobody finished and that is cancelled. */
    public record CancelledRequestView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String type,
            @Schema(requiredMode = REQUIRED) String summary,
            @Schema(requiredMode = REQUIRED) String requestedBy,
            @Schema(requiredMode = REQUIRED) Instant requestedAt) {}

    /** A purge's reach, estimated from table statistics without counting rows. */
    public record PluginPurgePlanView(
            @Schema(requiredMode = REQUIRED) String schema,
            @Schema(requiredMode = REQUIRED) List<PluginTableEstimateView> tables,
            @Schema(requiredMode = REQUIRED) long grants,
            @Schema(requiredMode = REQUIRED) long settings,
            @Schema(requiredMode = REQUIRED) long artifacts,
            @Schema(requiredMode = REQUIRED) long clusters) {}

    public record PluginTableEstimateView(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) long estimatedRows,
            @Schema(requiredMode = REQUIRED) long bytes) {}

    /** @param availableVersion absent when nothing newer is offered; {@code error} says when asking failed */
    public record PluginUpdateView(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String currentVersion,
            @Schema(nullable = true) String availableVersion,
            @Schema(nullable = true) String changeNotes,
            @Schema(nullable = true) String error) {}

    public record PluginInstallerView(
            @Schema(requiredMode = REQUIRED) UUID userId,
            @Schema(requiredMode = REQUIRED) String username,
            @Schema(requiredMode = REQUIRED) Instant grantedAt,
            @Schema(nullable = true) String grantedBy) {}

    public record GrantInstallerRequest(@NotBlank String username) {}
}
