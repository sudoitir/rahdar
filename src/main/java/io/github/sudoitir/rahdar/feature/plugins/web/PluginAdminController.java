package io.github.sudoitir.rahdar.feature.plugins.web;

import io.github.sudoitir.rahdar.feature.plugins.PluginAdministration;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.AddKeyRequest;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.GrantInstallerRequest;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginBudgetView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginChangesetView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginContributionsView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginDiffView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginIdentityProviderView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginInfoView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginInstallerView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginLicenseView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginMcpToolView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginPermissionView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginPlanView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginProblemReasonView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginPurgePlanView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginRemovalView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginTableEstimateView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginTrustView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginUpdateView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginUploadView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginVendorView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginViolationView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.PluginsView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.RahdarRestartView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.TrustPolicyRequest;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.TrustedKeyView;
import io.github.sudoitir.rahdar.feature.plugins.web.PluginAdminViews.TrustedKeysView;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.audit.web.AuditViews.AuditEventView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.PluginLicenseStore;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.ActivationPlan;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginHost;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginRefusedException;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginSummary;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PurgePlan;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.RahdarRestart;
import io.github.sudoitir.rahdar.kernel.plugin.internal.trust.PluginTrust;
import io.github.sudoitir.rahdar.kernel.plugin.internal.validation.ChangesetInfo;
import io.github.sudoitir.rahdar.kernel.plugin.internal.validation.Violation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin → Plugins (ADR-0099, ADR-0103). Everyone who administers users sees the inventory; only
 * an installer, in a browser session, changes it — and every change but an upload needs a
 * sign-in or step-up in the last five minutes. Activation answers {@code 202}: it runs on,
 * and its progress and outcome are the plugin's {@code status} and {@code progress}.
 */
@RestController
@RequestMapping("/admin/plugins")
@PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
@RequiredArgsConstructor
public class PluginAdminController {

    /** design.md §7: a plugin jar is at most 50 MB. */
    static final long MAX_UPLOAD_BYTES = 50L * 1024 * 1024;

    private final PluginAdministration administration;
    private final PluginHost host;
    private final RahdarRestart restart;
    private final AuditQueryService audit;
    private final PluginLicenseStore licenses;

    @GetMapping
    public PluginsView list() {
        var blocker = administration.installBlocker();
        var budget = host.connectionBudget();
        List<PluginSummary> plugins = host.list();
        List<String> unreleased = host.unreleased();
        Map<String, PluginLicenseStore.Summary> stored = licenses.summaries();
        return new PluginsView(
                blocker.isEmpty(),
                blocker.map(e -> new PluginProblemReasonView(e.type().slug(), e.getMessage()))
                        .orElse(null),
                administration.uploadEnabled(),
                host.safeMode(),
                host.safeModeReason().orElse(null),
                new PluginBudgetView(budget.maxConnections(), budget.inUse(), budget.limit(), budget.perPlugin()),
                new RahdarRestartView(
                        restart.supervised(),
                        !unreleased.isEmpty()
                                || plugins.stream()
                                        .anyMatch(p -> p.status() == PluginInstallStatus.NEEDS_RESTART || p.stuck()),
                        restart.restarting(),
                        restart.manualRestartAllowedAt().orElse(null),
                        RahdarRestart.MANUAL_COMMAND,
                        unreleased),
                plugins.stream()
                        .map(p -> view(p, stored.getOrDefault(p.id(), PluginLicenseStore.missing())))
                        .toList());
    }

    @GetMapping("/{id}")
    public PluginView get(@PathVariable String id) {
        return host.status(id)
                .map(p -> view(p, licenses.summary(id)))
                .orElseThrow(() -> notFound("No installed plugin '" + id + "'."));
    }

    /**
     * Stores or replaces the plugin's license file, sent as the raw request body of at most 64 KiB, and
     * answers with the license as the plugin's state shows it: unchecked until the plugin reports.
     */
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = PluginLicenseView.class)))
    @HeldResponse
    @PutMapping(path = "/{id}/license", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public PluginLicenseView uploadLicense(HttpServletRequest request, @PathVariable String id) throws IOException {
        // One byte past the limit is enough to tell an oversize body without reading the rest of it.
        byte[] content = request.getInputStream().readNBytes(PluginLicenseStore.MAX_BYTES + 1);
        administration.uploadLicense(id, content, stepUp(request));
        return license(licenses.summary(id));
    }

    @HeldResponse
    @DeleteMapping("/{id}/license")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeLicense(HttpServletRequest request, @PathVariable String id) {
        administration.removeLicense(id, stepUp(request));
    }

    /** The jar is the raw request body — never multipart, so nothing is parsed before this runs. */
    @PutMapping(path = "/upload", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public PluginUploadView upload(HttpServletRequest request) throws IOException {
        administration.installBlocker().ifPresent(e -> {
            throw e;
        });
        if (request.getContentLengthLong() > MAX_UPLOAD_BYTES) {
            throw new PluginUploadTooLargeException();
        }
        Path jar = Files.createTempFile(
                "plugin-upload-",
                ".jar",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            long bytes;
            try (InputStream in = request.getInputStream();
                    OutputStream out = Files.newOutputStream(jar)) {
                bytes = copyBounded(in, out);
            }
            if (bytes > MAX_UPLOAD_BYTES) {
                throw new PluginUploadTooLargeException();
            }
            var inspection = administration.upload(jar, bytes);
            return new PluginUploadView(
                    inspection.sha256(),
                    plan(inspection.plan()),
                    inspection.warnings().stream()
                            .map(PluginAdminController::violation)
                            .toList());
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    @GetMapping("/uploads/{sha256}")
    public PluginPlanView plan(@PathVariable String sha256) {
        return plan(administration.planUpload(sha256));
    }

    @DeleteMapping("/uploads/{sha256}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(@PathVariable String sha256) {
        administration.discardUpload(sha256);
    }

    @HeldResponse
    @PostMapping("/uploads/{sha256}/activate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PluginPlanView activate(
            HttpServletRequest request,
            @PathVariable String sha256,
            @RequestParam(defaultValue = "false") boolean acknowledge) {
        administration.requireStepUp(request);
        return plan(administration.activate(sha256, acknowledge));
    }

    @HeldResponse
    @PostMapping("/{id}/enable")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PluginPlanView enable(
            HttpServletRequest request,
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean acknowledge) {
        administration.requireStepUp(request);
        return plan(administration.enable(id, acknowledge));
    }

    @HeldResponse
    @PostMapping("/{id}/rollback")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PluginPlanView rollback(
            HttpServletRequest request,
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean acknowledge) {
        administration.requireStepUp(request);
        return plan(administration.rollback(id, acknowledge));
    }

    /**
     * What follows for approvals and for the audit trail when the plugin is disabled, or with {@code uninstall} when it is
     * uninstalled: what takes over, what ends, and what is in the way. Either is null when it is not about that.
     */
    @GetMapping("/{id}/removal")
    public PluginRemovalView removal(
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean cascade,
            @RequestParam(defaultValue = "false") boolean uninstall) {
        return PluginRemovalView.of(
                administration.approvalsWithout(id, cascade), administration.auditWithout(id, cascade, uninstall));
    }

    /**
     * Refused while other active plugins require it, unless {@code cascade} disables them too. When it decides about
     * approvals it is refused while the policies that take over could not work, and, unless {@code acceptUnheld} says so,
     * when changes it holds now would run without approval. When it hands its audit records over, this is the switch: it is
     * refused while something is in the way, and needs {@code acceptAudit}, because there is no way back.
     */
    @HeldResponse
    @PostMapping("/{id}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(
            HttpServletRequest request,
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean cascade,
            @RequestParam(defaultValue = "false") boolean acceptUnheld,
            @RequestParam(defaultValue = "false") boolean acceptAudit) {
        administration.requireStepUp(request);
        administration.disable(id, cascade, acceptUnheld, acceptAudit);
    }

    /** Stops and removes the plugin; its data stays until a purge. {@code acceptUnheld} is as for disabling it. */
    @HeldResponse
    @PostMapping("/{id}/uninstall")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void uninstall(
            HttpServletRequest request,
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean cascade,
            @RequestParam(defaultValue = "false") boolean acceptUnheld,
            @RequestParam(defaultValue = "false") boolean acceptAudit) {
        administration.requireStepUp(request);
        administration.uninstall(id, cascade, acceptUnheld, acceptAudit);
    }

    /** Deletes an uninstalled plugin's data for good; {@code dryRun=true} only estimates it. */
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = PluginPurgePlanView.class)))
    @HeldResponse
    @PostMapping("/{id}/purge")
    public PluginPurgePlanView purge(
            HttpServletRequest request, @PathVariable String id, @RequestParam(defaultValue = "false") boolean dryRun) {
        if (!dryRun) {
            administration.requireStepUp(request);
        }
        PurgePlan plan = administration.purge(id, dryRun);
        return new PluginPurgePlanView(
                plan.schema(),
                plan.tables().stream()
                        .map(t -> new PluginTableEstimateView(t.name(), t.estimatedRows(), t.bytes()))
                        .toList(),
                plan.grantsCount(),
                plan.settingsCount(),
                plan.artifactsCount(),
                plan.clustersCount());
    }

    /** Everything recorded about the plugin, newest first: who uploaded, activated, changed or removed it. */
    @GetMapping("/{id}/history")
    public PagedView<AuditEventView> history(
            @PathVariable String id,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return audit.forTarget("plugin", id, ResourceQuery.ofPage(page, size));
    }

    /** Restarts Rahdar for its plugins, when a supervisor will start it again (ADR-0104). */
    @PostMapping("/restart")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void restart(HttpServletRequest request) {
        administration.requireStepUp(request);
        administration.restartRahdar();
    }

    @PostMapping("/check-updates")
    public List<PluginUpdateView> checkUpdates() {
        return administration.checkForUpdates().stream()
                .map(a -> new PluginUpdateView(
                        a.id(), a.currentVersion(), a.availableVersion(), a.changeNotes(), a.error()))
                .toList();
    }

    /** Fetches the offered update and inspects it like an upload; activating it is a separate step. */
    @PostMapping("/{id}/download-update")
    @ResponseStatus(HttpStatus.CREATED)
    public PluginUploadView downloadUpdate(@PathVariable String id) {
        var inspection = administration.downloadUpdate(id);
        return new PluginUploadView(
                inspection.sha256(),
                plan(inspection.plan()),
                inspection.warnings().stream()
                        .map(PluginAdminController::violation)
                        .toList());
    }

    @GetMapping("/installers")
    public PagedView<PluginInstallerView> installers(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size)
                .paginate(
                        administration.installers().stream()
                                .map(i ->
                                        new PluginInstallerView(i.userId(), i.username(), i.grantedAt(), i.grantedBy()))
                                .toList(),
                        null);
    }

    @HeldResponse
    @PostMapping("/installers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void grantInstaller(HttpServletRequest request, @Valid @RequestBody GrantInstallerRequest body) {
        administration.requireStepUp(request);
        administration.grantInstaller(body.username());
    }

    @HeldResponse
    @DeleteMapping("/installers/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeInstaller(HttpServletRequest request, @PathVariable UUID userId) {
        administration.requireStepUp(request);
        administration.revokeInstaller(userId);
    }

    @GetMapping("/keys")
    public TrustedKeysView keys() {
        var keys = administration.keys();
        return new TrustedKeysView(
                keys.keys().stream().map(PluginAdminController::key).toList(),
                keys.allowUnverified(),
                keys.signedPlugins());
    }

    @HeldResponse
    @PostMapping("/keys")
    @ResponseStatus(HttpStatus.CREATED)
    public TrustedKeyView addKey(HttpServletRequest request, @Valid @RequestBody AddKeyRequest body) {
        return key(administration.addKey(body.name(), body.upload(), body.pem(), stepUp(request)));
    }

    @HeldResponse
    @DeleteMapping("/keys/{fingerprint}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeKey(HttpServletRequest request, @PathVariable String fingerprint) {
        administration.removeKey(fingerprint, stepUp(request));
    }

    @HeldResponse
    @PutMapping("/trust-policy")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void trustPolicy(HttpServletRequest request, @RequestBody TrustPolicyRequest body) {
        administration.setAllowUnverified(body.allowUnverified(), stepUp(request));
    }

    // ---- mapping ------------------------------------------------------------------------------

    private PluginView view(PluginSummary s, PluginLicenseStore.Summary stored) {
        boolean active = s.status() == PluginInstallStatus.ACTIVE;
        return new PluginView(
                s.id(),
                s.version(),
                s.status().dbValue(),
                s.failure(),
                s.progress(),
                s.stepStartedAt(),
                s.installedAt(),
                s.activatedAt(),
                s.installedBy(),
                s.sha256(),
                s.rollbackAvailable(),
                s.stuck(),
                active
                        ? "/plugin-ui/%s/%s/icon.svg"
                                .formatted(s.id(), s.sha256().substring(0, 8))
                        : null,
                active ? host.dependantsOf(s.id()) : List.of(),
                s.signerFingerprint(),
                s.signerSubject(),
                s.verified(),
                s.descriptor() != null && s.descriptor().isRequiresLicense() ? license(stored) : null,
                info(s.descriptor(), s.id(), s.vendor()));
    }

    private static PluginLicenseView license(PluginLicenseStore.Summary s) {
        return new PluginLicenseView(
                s.state(), s.expiresAt(), s.licensee(), s.detail(), s.uploadedAt(), s.uploadedBy(), s.reportedAt());
    }

    private static PluginInfoView info(PluginDescriptor d, String id, String vendor) {
        if (d == null) {
            return new PluginInfoView(
                    id,
                    id,
                    "Its stored descriptor could not be read.",
                    new PluginVendorView(vendor, null, null),
                    null,
                    null,
                    "",
                    null,
                    false,
                    null,
                    List.of(),
                    false,
                    new PluginContributionsView(
                            false, List.of(), List.of(), List.of(), List.of(), List.of(), false, false));
        }
        return new PluginInfoView(
                d.name(),
                d.title() == null ? d.name() : d.title(),
                d.description(),
                new PluginVendorView(
                        d.vendor().name(), d.vendor().url(), d.vendor().email()),
                d.license(),
                d.changeNotes(),
                d.rahdar().since(),
                d.rahdar().until(),
                d.activation() == PluginDescriptor.Activation.RESTART,
                d.updateUrl(),
                d.requires(),
                d.isRequiresLicense(),
                new PluginContributionsView(
                        d.ui(),
                        d.permissions().stream()
                                .map(p -> new PluginPermissionView(p.action(), p.description()))
                                .toList(),
                        d.settingKeys(),
                        d.streamTopics(),
                        d.mcpTools().stream()
                                .map(t -> new PluginMcpToolView(t.name(), t.posture(), t.description()))
                                .toList(),
                        d.identityProviders().stream()
                                .map(i -> new PluginIdentityProviderView(i.id(), i.label()))
                                .toList(),
                        d.audit().receive(),
                        d.audit().retentionHold()));
    }

    private static TrustedKeyView key(PluginTrust.TrustedKey k) {
        return new TrustedKeyView(
                k.fingerprint(),
                k.name(),
                k.subject(),
                k.addedAt(),
                k.addedBy(),
                k.source().name());
    }

    private static PluginPlanView plan(ActivationPlan p) {
        var d = p.diff();
        var t = p.trust();
        return new PluginPlanView(
                p.pluginId(),
                p.fromVersion(),
                p.toVersion(),
                p.activationClass().name(),
                p.pendingChangesets().stream()
                        .map(c -> new PluginChangesetView(c.id(), c.author(), c.reversible()))
                        .toList(),
                p.updateSql(),
                p.pendingChangesets().stream().allMatch(ChangesetInfo::reversible),
                new PluginDiffView(
                        sorted(d.permissionsAdded()),
                        sorted(d.permissionsRemoved()),
                        sorted(d.settingKeysAdded()),
                        sorted(d.settingKeysRemoved()),
                        sorted(d.streamTopicsAdded()),
                        sorted(d.streamTopicsRemoved()),
                        sorted(d.mcpToolsAdded()),
                        sorted(d.mcpToolsRemoved()),
                        sorted(d.identityProvidersAdded()),
                        sorted(d.identityProvidersRemoved()),
                        sorted(d.auditAdded()),
                        sorted(d.auditRemoved()),
                        sorted(d.clusterKindsAdded()),
                        sorted(d.clusterKindsRemoved())),
                p.rolesLosingPermission(),
                p.compatible(),
                p.missingRequires(),
                p.restart().name(),
                new PluginTrustView(
                        t.status().name(),
                        t.fingerprint(),
                        t.subject(),
                        t.keyName(),
                        t.previousFingerprint(),
                        t.signerChanged(),
                        t.allowed()),
                p.acknowledgements(),
                info(p.descriptor(), p.pluginId(), p.descriptor().vendor().name()));
    }

    static PluginViolationView violation(Violation v) {
        return new PluginViolationView(
                v.code(),
                v.message(),
                v.authorFix() == null ? "" : v.authorFix(),
                v.severity().name());
    }

    private static List<String> sorted(Collection<String> values) {
        return values.stream().sorted().toList();
    }

    private static PluginRefusedException notFound(String message) {
        return new PluginRefusedException(List.of(new Violation("not-found", message, "")));
    }

    /** Copies at most one byte past the limit, so an oversize body is detected without reading all of it. */
    private static long copyBounded(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int n;
        while (total <= MAX_UPLOAD_BYTES
                && (n = in.read(buffer, 0, (int) Math.min(buffer.length, MAX_UPLOAD_BYTES + 1 - total))) > 0) {
            out.write(buffer, 0, n);
            total += n;
        }
        return total;
    }

    /** The step-up an audited action runs inside its own audit row, so a refusal is recorded too. */
    private Runnable stepUp(HttpServletRequest request) {
        return () -> administration.requireStepUp(request);
    }
}
