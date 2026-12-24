package io.github.sudoitir.rahdar.feature.plugins;

import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch.Outlook;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginHost;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginSummary;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.UserAccounts;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated operations of {@link PluginAdministration}, which a replay reaches through a provider: the plugin runtime
 * collects every {@code @PluginApi} bean while it is being built, and the administration depends on that runtime. All are access control: they decide whose code runs in
 * Rahdar. They also carry {@code GATE_INTEGRITY} when they could remove or replace the approval provider or end what a
 * plugin keeps of the audit trail, and
 * always for installers, trusted keys and the trust policy, which decide what a replacement provider may be.
 */
@Configuration(proxyBeanMethods = false)
class PluginOperations {

    private static final String LABEL_PLUGIN = "Plugin";
    private static final String LABEL_STATUS = "Status";
    private static final String LABEL_AUDIT = "Audit records";
    private static final String UNIT_PLUGIN = "plugin";

    /** The most policies and requests a request to stop the approval provider lists one by one. */
    private static final int SHOWN = 20;

    record ActivateUpload(String sha256, boolean acknowledge) {}

    record EnablePlugin(String id, boolean acknowledge) {}

    record RollbackPlugin(String id, boolean acknowledge) {}

    /**
     * @param acceptUnheld true or absent, never false, so that a request of a release that did not have it reads and
     *     compares the same
     * @param follows what follows for approvals, as whoever asked saw it; absent when it is not about them
     * @param acceptAudit as {@code acceptUnheld}, for what moves or ends for the audit trail for good
     * @param auditFollows as {@code follows}, for the audit trail
     */
    record DisablePlugin(
            String id,
            boolean cascade,
            Boolean acceptUnheld,
            String follows,
            Boolean acceptAudit,
            String auditFollows) {

        DisablePlugin {
            acceptUnheld = Boolean.TRUE.equals(acceptUnheld) ? Boolean.TRUE : null;
            acceptAudit = Boolean.TRUE.equals(acceptAudit) ? Boolean.TRUE : null;
        }
    }

    /** The parameters are those of {@link DisablePlugin}. */
    record UninstallPlugin(
            String id,
            boolean cascade,
            Boolean acceptUnheld,
            String follows,
            Boolean acceptAudit,
            String auditFollows) {

        UninstallPlugin {
            acceptUnheld = Boolean.TRUE.equals(acceptUnheld) ? Boolean.TRUE : null;
            acceptAudit = Boolean.TRUE.equals(acceptAudit) ? Boolean.TRUE : null;
        }
    }

    record PurgePlugin(String id) {}

    record PutLicense(String id, String contentBase64, String sha256, int size) {}

    record DeleteLicense(String id) {}

    record GrantInstaller(String username) {}

    record RevokeInstaller(UUID userId) {}

    record AddTrustKey(String name, String uploadSha256, String pem) {}

    record RemoveTrustKey(String fingerprint) {}

    record SetTrustPolicy(boolean allowUnverified) {}

    /** Asked for when needed: the plugin runtime collects the gated operations while it is being built. */
    private final ObjectProvider<PluginHost> hosts;

    private final ApprovalProviderRegistry providers;
    private final ObjectProvider<ApprovalSwitch> approvals;
    private final ObjectProvider<AuditSwitch> auditSwitches;

    PluginOperations(
            ObjectProvider<PluginHost> hosts,
            ApprovalProviderRegistry providers,
            ObjectProvider<ApprovalSwitch> approvals,
            ObjectProvider<AuditSwitch> auditSwitches) {
        this.hosts = hosts;
        this.providers = providers;
        this.approvals = approvals;
        this.auditSwitches = auditSwitches;
    }

    /** What follows for the audit trail, if it is still what whoever asked saw. */
    private Optional<AuditOutlook> auditAfter(String id, boolean cascade, boolean uninstall, String follows) {
        AuditSwitch audits = follows == null ? null : auditSwitches.getIfAvailable();
        return audits == null
                ? Optional.empty()
                : audits.outlook(host().leaving(id, cascade), uninstall)
                        .filter(outlook -> outlook.follows().equals(follows));
    }

    @Bean
    GatedOperation<ActivateUpload> pluginActivateUploadOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.activate-upload", ActivateUpload.class) {
            @Override
            public Set<Trait> traits(ActivateUpload p) {
                return access(providers.uploadDeclaresProvider(p.sha256())
                        || host().uploadPluginId(p.sha256())
                                .filter(providers::isProviderPlugin)
                                .isPresent());
            }

            @Override
            public String summary(ActivateUpload p) {
                return "Install or update plugin " + pluginOf(p) + " from an upload";
            }

            @Override
            public List<DisplayRow> display(ActivateUpload p) {
                return List.of(
                        DisplayRow.of(LABEL_PLUGIN, pluginOf(p)),
                        DisplayRow.of("Upload (sha256)", p.sha256()),
                        DisplayRow.of("Current version", versionOf(pluginOf(p))));
            }

            @Override
            public Effect estimate(ActivateUpload p) {
                return new Effect(1, UNIT_PLUGIN, etag(pluginOf(p), shaOf(pluginOf(p)), p.sha256()), null);
            }

            @Override
            public void replay(ActivateUpload p) {
                service.getObject().activate(p.sha256(), p.acknowledge());
            }
        };
    }

    @Bean
    GatedOperation<EnablePlugin> pluginEnableOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.enable", EnablePlugin.class) {
            @Override
            public Set<Trait> traits(EnablePlugin p) {
                return access(providers.isProviderPlugin(p.id()));
            }

            @Override
            public String summary(EnablePlugin p) {
                return "Enable plugin " + p.id();
            }

            @Override
            public List<DisplayRow> display(EnablePlugin p) {
                return ChangedRows.of(
                        DisplayRow.of(LABEL_PLUGIN, p.id()), new DisplayRow(LABEL_STATUS, statusOf(p.id()), "enabled"));
            }

            @Override
            public Effect estimate(EnablePlugin p) {
                return new Effect(1, UNIT_PLUGIN, etag(p.id(), shaOf(p.id()), statusOf(p.id())), null);
            }

            @Override
            public void replay(EnablePlugin p) {
                service.getObject().enable(p.id(), p.acknowledge());
            }
        };
    }

    @Bean
    GatedOperation<RollbackPlugin> pluginRollbackOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.rollback", RollbackPlugin.class) {
            @Override
            public Set<Trait> traits(RollbackPlugin p) {
                // The version it returns to may declare the provider the current one does not.
                return access(providers.isProviderPlugin(p.id()) || host().rollbackDeclaresProvider(p.id()));
            }

            @Override
            public String summary(RollbackPlugin p) {
                return "Roll plugin " + p.id() + " back to its previous version";
            }

            @Override
            public List<DisplayRow> display(RollbackPlugin p) {
                return List.of(
                        DisplayRow.of(LABEL_PLUGIN, p.id()), DisplayRow.of("Current version", versionOf(p.id())));
            }

            @Override
            public Effect estimate(RollbackPlugin p) {
                return new Effect(1, UNIT_PLUGIN, etag(p.id(), shaOf(p.id())), null);
            }

            @Override
            public void replay(RollbackPlugin p) {
                service.getObject().rollback(p.id(), p.acknowledge());
            }
        };
    }

    @Bean
    GatedOperation<DisablePlugin> pluginDisableOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.disable", DisablePlugin.class) {
            @Override
            public Set<Trait> traits(DisablePlugin p) {
                return access(removesProvider(p.id(), p.cascade()) || endsAuditKeeping(p.id(), p.cascade(), false));
            }

            @Override
            public String summary(DisablePlugin p) {
                return "Disable plugin " + p.id() + whatFollows(seen(p.id(), p.cascade(), p.follows()));
            }

            @Override
            public List<DisplayRow> display(DisablePlugin p) {
                List<DisplayRow> rows = new ArrayList<>(ChangedRows.of(
                        DisplayRow.of(LABEL_PLUGIN, p.id()),
                        new DisplayRow(LABEL_STATUS, statusOf(p.id()), "disabled"),
                        DisplayRow.of("Also its dependents", String.valueOf(p.cascade()))));
                Optional<AuditOutlook> audit = auditAfter(p.id(), p.cascade(), false, p.auditFollows());
                if (audit.isPresent()) {
                    rows.addAll(AuditRows.of(audit.get()));
                } else if (mayHoldAudit(p.id())) {
                    rows.add(DisplayRow.of(LABEL_AUDIT, "none is deleted while the plugin is disabled"));
                }
                seen(p.id(), p.cascade(), p.follows()).ifPresent(outlook -> rows.addAll(approvalRows(outlook)));
                return List.copyOf(rows);
            }

            @Override
            public Effect estimate(DisablePlugin p) {
                return leavingEffect(p.id(), p.cascade());
            }

            @Override
            public void replay(DisablePlugin p) {
                service.getObject().replay(p);
            }
        };
    }

    @Bean
    GatedOperation<UninstallPlugin> pluginUninstallOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.uninstall", UninstallPlugin.class) {
            @Override
            public Set<Trait> traits(UninstallPlugin p) {
                return access(removesProvider(p.id(), p.cascade()) || endsAuditKeeping(p.id(), p.cascade(), true));
            }

            @Override
            public String summary(UninstallPlugin p) {
                return "Uninstall plugin " + p.id() + whatFollows(seen(p.id(), p.cascade(), p.follows()));
            }

            @Override
            public List<DisplayRow> display(UninstallPlugin p) {
                List<DisplayRow> rows = new ArrayList<>(List.of(
                        DisplayRow.of(LABEL_PLUGIN, p.id()),
                        DisplayRow.of("Also its dependents", String.valueOf(p.cascade()))));
                Optional<AuditOutlook> audit = auditAfter(p.id(), p.cascade(), true, p.auditFollows());
                if (audit.isPresent()) {
                    rows.addAll(AuditRows.of(audit.get()));
                } else if (mayHoldAudit(p.id())) {
                    rows.add(DisplayRow.of(LABEL_AUDIT, "the ones it holds back are no longer kept"));
                }
                seen(p.id(), p.cascade(), p.follows()).ifPresent(outlook -> rows.addAll(approvalRows(outlook)));
                return List.copyOf(rows);
            }

            @Override
            public Effect estimate(UninstallPlugin p) {
                return leavingEffect(p.id(), p.cascade());
            }

            @Override
            public void replay(UninstallPlugin p) {
                service.getObject().replay(p);
            }
        };
    }

    @Bean
    GatedOperation<PurgePlugin> pluginPurgeOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.purge", PurgePlugin.class) {
            @Override
            public Set<Trait> traits(PurgePlugin p) {
                Set<Trait> traits = EnumSet.of(Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE);
                if (providers.isProviderPlugin(p.id())) {
                    traits.add(Trait.GATE_INTEGRITY);
                }
                return traits;
            }

            @Override
            public String summary(PurgePlugin p) {
                return "Purge the data of plugin " + p.id();
            }

            @Override
            public List<DisplayRow> display(PurgePlugin p) {
                return List.of(DisplayRow.of(LABEL_PLUGIN, p.id()), DisplayRow.of(LABEL_STATUS, statusOf(p.id())));
            }

            @Override
            public Effect estimate(PurgePlugin p) {
                return new Effect(
                        1, UNIT_PLUGIN, etag(p.id(), shaOf(p.id()), statusOf(p.id())), "Drops the plugin's schema.");
            }

            @Override
            public void replay(PurgePlugin p) {
                service.getObject().purge(p.id(), false);
            }
        };
    }

    @Bean
    GatedOperation<PutLicense> pluginLicensePutOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.license.put", PutLicense.class) {
            @Override
            public Set<String> redactedPaths() {
                return Set.of("/contentBase64");
            }

            @Override
            public String summary(PutLicense p) {
                return "Store a license file for plugin " + p.id();
            }

            @Override
            public List<DisplayRow> display(PutLicense p) {
                return List.of(
                        DisplayRow.of(LABEL_PLUGIN, p.id()),
                        DisplayRow.of("License file (sha256)", p.sha256()),
                        DisplayRow.of("Size", p.size() + " bytes"));
            }

            @Override
            public Effect estimate(PutLicense p) {
                return new Effect(1, "license", etag(p.id(), p.sha256()), null);
            }

            @Override
            public void replay(PutLicense p) {
                service.getObject().uploadLicense(p.id(), Base64.getDecoder().decode(p.contentBase64()), () -> {});
            }
        };
    }

    @Bean
    GatedOperation<DeleteLicense> pluginLicenseDeleteOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.license.delete", DeleteLicense.class) {
            @Override
            public String summary(DeleteLicense p) {
                return "Remove the license file of plugin " + p.id();
            }

            @Override
            public List<DisplayRow> display(DeleteLicense p) {
                return List.of(DisplayRow.of(LABEL_PLUGIN, p.id()));
            }

            @Override
            public Effect estimate(DeleteLicense p) {
                return new Effect(1, "license", etag(p.id()), null);
            }

            @Override
            public void replay(DeleteLicense p) {
                service.getObject().removeLicense(p.id(), () -> {});
            }
        };
    }

    @Bean
    GatedOperation<GrantInstaller> pluginInstallerAddOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.installer.add", GrantInstaller.class) {
            @Override
            public Set<Trait> traits(GrantInstaller p) {
                return access(true);
            }

            @Override
            public String summary(GrantInstaller p) {
                return "Let " + p.username() + " install plugins";
            }

            @Override
            public List<DisplayRow> display(GrantInstaller p) {
                return List.of(DisplayRow.of("User", p.username()));
            }

            @Override
            public Effect estimate(GrantInstaller p) {
                return new Effect(1, "installer", etag(p.username()), null);
            }

            @Override
            public void replay(GrantInstaller p) {
                service.getObject().grantInstaller(p.username());
            }
        };
    }

    @Bean
    GatedOperation<RevokeInstaller> pluginInstallerRemoveOperation(
            ObjectProvider<PluginAdministration> service, UserAccounts accounts) {
        return new AccessOperation<>("plugin.installer.remove", RevokeInstaller.class) {
            @Override
            public Set<Trait> traits(RevokeInstaller p) {
                return access(true);
            }

            @Override
            public String summary(RevokeInstaller p) {
                return "Stop letting " + username(p) + " install plugins";
            }

            @Override
            public List<DisplayRow> display(RevokeInstaller p) {
                return List.of(DisplayRow.of("User", username(p)));
            }

            private String username(RevokeInstaller p) {
                return accounts.byId(p.userId())
                        .map(UserAccounts.Account::username)
                        .orElseGet(() -> p.userId().toString());
            }

            @Override
            public Effect estimate(RevokeInstaller p) {
                return new Effect(1, "installer", etag(p.userId()), null);
            }

            @Override
            public void replay(RevokeInstaller p) {
                service.getObject().revokeInstaller(p.userId());
            }
        };
    }

    @Bean
    GatedOperation<AddTrustKey> pluginTrustKeyAddOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.trust-key.add", AddTrustKey.class) {
            @Override
            public Set<Trait> traits(AddTrustKey p) {
                return access(true);
            }

            @Override
            public String summary(AddTrustKey p) {
                return "Trust the publisher key " + p.name();
            }

            @Override
            public List<DisplayRow> display(AddTrustKey p) {
                return List.of(
                        DisplayRow.of("Key name", p.name()),
                        DisplayRow.of("Taken from", p.uploadSha256() != null ? "upload " + p.uploadSha256() : "a PEM"));
            }

            @Override
            public Effect estimate(AddTrustKey p) {
                return new Effect(1, "key", etag(p.name(), p.uploadSha256(), p.pem()), null);
            }

            @Override
            public void replay(AddTrustKey p) {
                service.getObject().addKey(p.name(), p.uploadSha256(), p.pem(), () -> {});
            }
        };
    }

    @Bean
    GatedOperation<RemoveTrustKey> pluginTrustKeyRemoveOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.trust-key.remove", RemoveTrustKey.class) {
            @Override
            public Set<Trait> traits(RemoveTrustKey p) {
                return access(true);
            }

            @Override
            public String summary(RemoveTrustKey p) {
                return "Stop trusting the publisher key " + p.fingerprint();
            }

            @Override
            public List<DisplayRow> display(RemoveTrustKey p) {
                return List.of(DisplayRow.of("Key (fingerprint)", p.fingerprint()));
            }

            @Override
            public Effect estimate(RemoveTrustKey p) {
                return new Effect(1, "key", etag(p.fingerprint()), null);
            }

            @Override
            public void replay(RemoveTrustKey p) {
                service.getObject().removeKey(p.fingerprint(), () -> {});
            }
        };
    }

    @Bean
    GatedOperation<SetTrustPolicy> pluginTrustPolicySetOperation(ObjectProvider<PluginAdministration> service) {
        return new AccessOperation<>("plugin.trust-policy.set", SetTrustPolicy.class) {
            @Override
            public Set<Trait> traits(SetTrustPolicy p) {
                return access(true);
            }

            @Override
            public String summary(SetTrustPolicy p) {
                return (p.allowUnverified() ? "Allow" : "Refuse") + " plugins that are not signed by a trusted key";
            }

            @Override
            public List<DisplayRow> display(SetTrustPolicy p) {
                return List.of(new DisplayRow(
                        "Allow unverified plugins",
                        String.valueOf(!p.allowUnverified()),
                        String.valueOf(p.allowUnverified())));
            }

            @Override
            public Effect estimate(SetTrustPolicy p) {
                return new Effect(1, "policy", etag("trust-policy"), null);
            }

            @Override
            public void replay(SetTrustPolicy p) {
                service.getObject().setAllowUnverified(p.allowUnverified(), () -> {});
            }
        };
    }

    private PluginHost host() {
        return hosts.getObject();
    }

    /**
     * Whether disabling or uninstalling {@code id} (and, with {@code cascade}, what depends on it) could remove the
     * provider. Nothing done to a plugin removes the built-in one.
     */
    private boolean removesProvider(String id, boolean cascade) {
        if (providers.isProviderPlugin(id)) {
            return true;
        }
        try {
            return cascade
                    && providers.armed().filter(armed -> !armed.builtIn()).isPresent();
        } catch (ApprovalUnavailableException _) {
            return true;
        }
    }

    /** Whether what the plugin keeps of the audit trail moves or ends for good: evidence, like the approvals themselves. */
    private boolean endsAuditKeeping(String id, boolean cascade, boolean uninstall) {
        AuditSwitch audits = auditSwitches.getIfAvailable();
        return audits != null
                && audits.outlook(host().leaving(id, cascade), uninstall)
                        .filter(AuditOutlook::needsConfirmation)
                        .isPresent();
    }

    // ---- when the approval provider stops -------------------------------------------------------------

    private Optional<Outlook> outlook(String id, boolean cascade) {
        return approvals.getObject().outlook(host().leaving(id, cascade));
    }

    /**
     * What follows, for what an approver reads: only as the request pins it. Read again it could be another text than the
     * one that takes effect, when the policies are swapped in between.
     */
    private Optional<Outlook> seen(String id, boolean cascade, String follows) {
        Optional<Outlook> outlook = outlook(id, cascade);
        if (follows != null && !follows.equals(outlook.map(Outlook::follows).orElse(null))) {
            throw new StalePreviewException(
                    "What follows for approvals was changed while this was being asked for. Look at it again.");
        }
        return outlook;
    }

    private static String whatFollows(Optional<Outlook> outlook) {
        return outlook.map(o -> {
                    if (!o.policies().isEmpty()) {
                        return ", after which the built-in approval policies decide";
                    }
                    return o.holdsNow() ? ", which turns approvals off" : "";
                })
                .orElse("");
    }

    /**
     * What each policy says and which roles gain or lose something is part of what is approved: when any of it changes
     * before the request runs, it has to be asked for again. Which requests are open is not, because that changes all the
     * time.
     */
    private Effect leavingEffect(String id, boolean cascade) {
        Optional<Outlook> outlook = outlook(id, cascade);
        if (outlook.isEmpty()) {
            return new Effect(1, UNIT_PLUGIN, AccessOperation.etag(id, shaOf(id), statusOf(id)), null);
        }
        Outlook follows = outlook.get();
        return new Effect(
                1,
                UNIT_PLUGIN,
                AccessOperation.etag(id, shaOf(id), statusOf(id), follows.follows()),
                consequence(follows));
    }

    private static String consequence(Outlook follows) {
        int count = follows.policies().size();
        if (count == 0) {
            return follows.holdsNow() ? "No change needs a second person afterwards." : null;
        }
        return count == 1 ? "1 approval policy takes over." : count + " approval policies take over.";
    }

    private static List<DisplayRow> approvalRows(Outlook follows) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(new DisplayRow(
                "Who decides about approvals",
                "plugin " + follows.pluginId(),
                follows.policies().isEmpty() ? "nobody: nothing is held" : "the built-in approval policies"));
        shown(follows.policies())
                .forEach(policy -> rows.add(
                        DisplayRow.of("Policy \"" + policy.name() + "\", version " + policy.version(), policy.says())));
        more(follows.policies()).ifPresent(more -> rows.add(DisplayRow.of("More policies", more)));
        shown(follows.notTaken())
                .forEach(policy ->
                        rows.add(DisplayRow.of("Not taken over: \"" + policy.name() + "\"", policy.reason())));
        more(follows.notTaken()).ifPresent(more -> rows.add(DisplayRow.of("More that are not taken over", more)));
        rows.add(DisplayRow.of(
                "Handed over by the plugin",
                follows.handedOverAt() == null
                        ? "nothing since it decides, so what it holds and these policies do not cannot be told"
                        : follows.handedOverAt() + ", by " + follows.handedOverBy()
                                + "; what it left out or changed since cannot be told"));
        addRoles(rows, "got at the hand-over", follows.given());
        addRoles(rows, "gets", follows.grants());
        addRoles(rows, "loses", follows.takenBack());
        shown(follows.noticeRoutes())
                .forEach(
                        route -> rows.add(DisplayRow.of("Approval requests told to " + route.channel(), route.says())));
        more(follows.noticeRoutes())
                .ifPresent(more -> rows.add(DisplayRow.of("More channels told about approval requests", more)));
        rows.add(DisplayRow.of(
                "Open requests that are cancelled",
                String.valueOf(follows.openRequests().size())));
        shown(follows.openRequests())
                .forEach(request -> rows.add(
                        DisplayRow.of("Cancelled, from " + request.requester().username(), request.summary())));
        return rows;
    }

    private static void addRoles(List<DisplayRow> rows, String what, List<RoleGrant> grants) {
        shown(grants)
                .forEach(grant -> rows.add(DisplayRow.of("Role " + grant.role() + " " + what, grant.permission())));
        more(grants).ifPresent(more -> rows.add(DisplayRow.of("More roles, each " + what, more)));
    }

    private static <T> List<T> shown(List<T> all) {
        return all.subList(0, Math.min(all.size(), SHOWN));
    }

    private static Optional<String> more(List<?> all) {
        return all.size() > SHOWN ? Optional.of(String.valueOf(all.size() - SHOWN)) : Optional.empty();
    }

    private String pluginOf(ActivateUpload p) {
        return host().uploadPluginId(p.sha256()).orElse(p.sha256());
    }

    private String versionOf(String id) {
        return host().status(id).map(PluginSummary::version).orElse(null);
    }

    private String shaOf(String id) {
        return host().status(id).map(PluginSummary::sha256).orElse("none");
    }

    /** Whether the plugin can keep audit records from being deleted: disabling and uninstalling it then differ in more than the plugin. */
    private boolean mayHoldAudit(String id) {
        return host().status(id)
                .map(summary -> summary.descriptor().audit().retentionHold())
                .orElse(false);
    }

    private String statusOf(String id) {
        return host().status(id).map(summary -> summary.status().dbValue()).orElse("not installed");
    }
}
