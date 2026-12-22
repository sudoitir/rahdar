package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginBridge;
import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.PluginStatusChanged;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Who the approval gate waits for (ADR-0179, ADR-0295). {@link #armed()} is the one answer to that, for everything
 * that asks, and it is never cached, so it cannot be stale. In order:
 *
 * <ol>
 *   <li>The plugin whose install declares {@code approvalProvider} and is meant to be running ({@link
 *       PluginInstallStatus#desiredActive()}: starting, active, failed, needing a restart or incompatible), by one
 *       indexed read of {@code plugin_install}. The gate stays armed while that plugin is down and gated operations
 *       fail closed; the built-in provider never stands in for it.
 *   <li>The {@link BuiltInApprovalProvider}, while it says it enforces.
 *   <li>Nobody, and nothing is held.
 * </ol>
 *
 * <p>{@link #attached(String)} is the provider itself, when it can be asked on this replica. As a {@link PluginBridge}
 * this finds a plugin's when the plugin activates.
 *
 * <p>Arming and disarming are logged at INFO, and so is the state at boot.
 */
@Component
@Slf4j
public class ApprovalProviderRegistry implements PluginBridge {

    /** The statuses a plugin is meant to run in, as the text of a PostgreSQL array. */
    private static final String DESIRED_ACTIVE =
            PluginInstallStatus.desiredActiveDbValues().stream().collect(Collectors.joining(",", "{", "}"));

    private static final String ARMED_SQL =
            "SELECT id, descriptor->'approvalProvider'->>'approverPermission' FROM plugin_install"
                    + " WHERE approval_provider AND status = ANY (?::text[]) ORDER BY id LIMIT 1";

    /** As long as a provider has by default to decide. Fixed, because the settings are of a module that needs this one. */
    static final Duration ENFORCING_TIMEOUT = Duration.ofSeconds(3);

    private record Attached(PluginHandle handle, ApprovalProvider provider) {}

    private final JdbcTemplate jdbc;

    /** Asked for when needed: its module depends on this one. */
    private final ObjectProvider<BuiltInApprovalProvider> builtIn;

    private final Map<String, Attached> attached = new ConcurrentHashMap<>();
    private String lastArmed;

    public ApprovalProviderRegistry(JdbcTemplate jdbc, ObjectProvider<BuiltInApprovalProvider> builtIn) {
        this.jdbc = jdbc;
        this.builtIn = builtIn;
    }

    /**
     * The provider that decides now, whether or not it can be asked here.
     *
     * @param approverPermission the permission its approvers hold; a plugin's is read from the installed descriptor, so
     *     it is known while the plugin is down, and is null when that descriptor names none
     */
    public record Armed(String id, String approverPermission) {

        /** Whether it is the {@link BuiltInApprovalProvider} and not a plugin's. */
        public boolean builtIn() {
            return BuiltInApprovalProvider.ID.equals(id);
        }
    }

    /**
     * The provider that decides now, or empty when nothing is held.
     *
     * @throws ApprovalUnavailableException when that cannot be told. It is never answered with "nobody": the caller
     *     must not go on as if approvals were off
     */
    public Optional<Armed> armed() {
        try {
            Optional<Armed> plugin = armedPlugin(jdbc);
            if (plugin.isPresent()) {
                return plugin;
            }
            return Optional.ofNullable(builtIn.getIfAvailable())
                    .filter(BuiltInApprovalProvider::enforcing)
                    .map(provider -> new Armed(BuiltInApprovalProvider.ID, provider.approverPermission()));
        } catch (RuntimeException e) {
            log.warn("approval-gate could not tell which provider decides; failing closed", e);
            throw new ApprovalUnavailableException(
                    "Whether this needs approval could not be told, so nothing was run. Try again.", e);
        }
    }

    /** The id of the {@link #armed()} provider: a plugin's, or {@link BuiltInApprovalProvider#ID}. */
    public Optional<String> armedProviderId() {
        return armed().map(Armed::id);
    }

    private static Optional<Armed> armedPlugin(JdbcOperations jdbc) {
        return jdbc
                .query(ARMED_SQL, (rs, row) -> new Armed(rs.getString(1), rs.getString(2)), DESIRED_ACTIVE)
                .stream()
                .findFirst();
    }

    /**
     * The plugin that decides now, running or not; empty when the built-in provider or nobody does.
     *
     * @throws ApprovalUnavailableException when that cannot be told
     */
    public Optional<String> armedPluginId() {
        try {
            return armedPluginId(jdbc);
        } catch (DataAccessException e) {
            throw new ApprovalUnavailableException("Which plugin decides about approvals could not be told.", e);
        }
    }

    /** The same by the caller's own means, such as with a time limit, and by one read of the plugin's row alone. */
    public static Optional<String> armedPluginId(JdbcOperations jdbc) {
        return armedPlugin(jdbc).map(Armed::id);
    }

    /** The permission the {@link #armed()} provider's approvers hold; empty when no provider is armed. */
    public Optional<String> armedApproverPermission() {
        return armed().map(Armed::approverPermission);
    }

    /**
     * The permissions that enough people must keep: the armed provider's while it holds anything, and the built-in
     * one's while it would hold something as soon as the plugin that decides now is gone. Asked inside the transaction
     * of an access change, which is refused when this throws.
     *
     * @throws ApprovalUnavailableException as {@link #armed()} does
     */
    public Set<String> keptApproverPermissions() {
        Set<String> kept = new LinkedHashSet<>();
        Optional<Armed> armed = armed();
        armed.filter(this::enforcing).map(Armed::approverPermission).ifPresent(kept::add);
        if (armed.isPresent() && !armed.get().builtIn()) {
            try {
                Optional.ofNullable(builtIn.getIfAvailable())
                        .filter(BuiltInApprovalProvider::enforcing)
                        .map(BuiltInApprovalProvider::approverPermission)
                        .ifPresent(kept::add);
            } catch (RuntimeException e) {
                throw new ApprovalUnavailableException(
                        "Whether approval policies wait behind the plugin could not be told, so nothing was changed."
                                + " Try again.",
                        e);
            }
        }
        return kept;
    }

    /**
     * Whether the armed provider holds anything now. The built-in one does, or it would not be armed; a plugin that
     * cannot say within {@link #ENFORCING_TIMEOUT}, or is not here, is taken to. The limit is there because an access
     * change asks inside its transaction, under the lock that every other access change waits for.
     */
    public boolean enforcing(Armed armed) {
        if (armed.builtIn()) {
            return true;
        }
        try {
            return attached(armed.id())
                    .map(plugin -> inTime(plugin.provider()::enforcing))
                    .orElse(true);
        } catch (RuntimeException e) {
            log.warn("approval-gate provider could not say whether it enforces; treating it as enforcing", e);
            return true;
        }
    }

    /** Runs the call on a thread of its own and stops waiting, and interrupts it, when it takes too long. */
    private static <T> T inTime(Callable<T> call) {
        FutureTask<T> answer = new FutureTask<>(call);
        Thread.ofVirtual().name("approval-enforcing").start(answer);
        try {
            return answer.get(ENFORCING_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            answer.cancel(true);
            throw new ApprovalUnavailableException(
                    "The approval provider did not answer within " + ENFORCING_TIMEOUT.toSeconds() + " s", e);
        } catch (InterruptedException e) {
            answer.cancel(true);
            Thread.currentThread().interrupt();
            throw new ApprovalUnavailableException("Interrupted while waiting for the approval provider", e);
        } catch (ExecutionException e) {
            throw new ApprovalUnavailableException("The approval provider failed to answer", e.getCause());
        }
    }

    /** Whether the installed plugin declares {@code approvalProvider}, running or not, so that changing it can re-arm or disarm the gate. */
    public boolean isProviderPlugin(String pluginId) {
        return jdbc
                .queryForList("SELECT approval_provider FROM plugin_install WHERE id = ?", Boolean.class, pluginId)
                .stream()
                .anyMatch(Boolean.TRUE::equals);
    }

    /** Whether the installed plugin declares {@code permission} for the whole installation, running or not. */
    public boolean declaresGlobalPermission(String pluginId, String permission) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM plugin_install i,"
                        + " jsonb_array_elements(coalesce(i.descriptor->'permissions', '[]'::jsonb)) p"
                        + " WHERE i.id = ? AND p->>'action' = ? AND p->>'scope' = 'global')",
                Boolean.class,
                pluginId,
                permission));
    }

    /** Whether a pending upload's descriptor declares {@code approvalProvider}; read from the stored descriptor, never by planning. */
    public boolean uploadDeclaresProvider(String sha256) {
        return jdbc
                .queryForList(
                        "SELECT jsonb_typeof(descriptor->'approvalProvider') = 'object' FROM plugin_upload WHERE sha256 = ?",
                        Boolean.class,
                        sha256)
                .stream()
                .anyMatch(Boolean.TRUE::equals);
    }

    /**
     * The provider {@code providerId} when it can be asked on this replica, with the permission its approvers need. The
     * built-in one always can. A plugin's can while the plugin is attached: each call runs inside the plugin, with its
     * class loader and counted in flight so that an unload waits for it, and a checked failure becomes an {@link
     * ApprovalUnavailableException}. That it can be asked does not make it the armed one.
     */
    public Optional<AttachedProvider> attached(String providerId) {
        if (BuiltInApprovalProvider.ID.equals(providerId)) {
            return Optional.ofNullable(builtIn.getIfAvailable())
                    .map(provider -> new AttachedProvider(providerId, provider.approverPermission(), provider));
        }
        Attached found = providerId == null ? null : attached.get(providerId);
        return found == null
                ? Optional.empty()
                : Optional.of(new AttachedProvider(
                        providerId,
                        found.handle().descriptor().approvalProvider().approverPermission(),
                        found.provider()));
    }

    /**
     * A provider that can be asked on this replica.
     *
     * @param approverPermission the permission it declares that approvers must hold
     */
    public record AttachedProvider(String id, String approverPermission, ApprovalProvider provider) {}

    @Override
    public void attach(PluginHandle handle) {
        if (handle.descriptor().approvalProvider() == null) {
            return;
        }
        if (BuiltInApprovalProvider.ID.equals(handle.id())) {
            throw new IllegalStateException("The provider id \"%s\" is reserved".formatted(handle.id()));
        }
        var beans = handle.beansOfType(ApprovalProvider.class);
        if (beans.size() != 1) {
            throw new IllegalStateException(
                    "Plugin \"%s\" declares approvalProvider in plugin.json and must have exactly one ApprovalProvider bean, found %d"
                            .formatted(handle.id(), beans.size()));
        }
        attached.put(
                handle.id(),
                new Attached(
                        handle,
                        new PluginBound(handle, beans.values().iterator().next())));
        observe(Optional.of(handle.id()), "attached on this replica");
    }

    @Override
    public void detach(PluginHandle handle) {
        Attached current = attached.get(handle.id());
        if (current != null && current.handle() == handle) {
            attached.remove(handle.id(), current);
        }
    }

    @EventListener
    void onReady(ApplicationReadyEvent ready) {
        Optional<String> armed;
        try {
            armed = armedProviderId();
        } catch (ApprovalUnavailableException _) {
            // Logged where it failed. The gate fails closed, and starting is how an operator gets to repair it.
            return;
        }
        synchronized (this) {
            lastArmed = armed.orElse(null);
        }
        log.info("approval-gate state={} provider={}", armed.isPresent() ? "armed" : "not-armed", armed.orElse("none"));
    }

    /** Runs inside the transaction that changed the row, which the arming read would not yet see. */
    @EventListener
    void onStatusChanged(PluginStatusChanged changed) {
        boolean wasProvider;
        synchronized (this) {
            wasProvider = changed.pluginId().equals(lastArmed);
        }
        if (wasProvider) {
            observe(Optional.empty(), "plugin %s by %s".formatted(changed.to().dbValue(), changed.actor()));
        }
    }

    private synchronized void observe(Optional<String> armed, String why) {
        String now = armed.orElse(null);
        if (Objects.equals(now, lastArmed)) {
            return;
        }
        lastArmed = now;
        String state = "armed";
        if (now == null) {
            // Not asked here: a failing read would undo the transaction that removes the plugin.
            state = builtIn.getIfAvailable() == null ? "disarmed" : "left-to-built-in";
        }
        log.info("approval-gate state={} provider={} reason=\"{}\"", state, now == null ? "none" : now, why);
    }

    /** Runs {@code call} inside the plugin; a checked failure means the plugin could not answer. */
    static <T> T inPlugin(PluginHandle handle, Callable<T> call) {
        try {
            return handle.runInPlugin(call);
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApprovalUnavailableException(
                    "The call into plugin \"%s\" was interrupted".formatted(handle.id()), e);
        } catch (Exception e) {
            throw new ApprovalUnavailableException("The call into plugin \"%s\" failed".formatted(handle.id()), e);
        }
    }

    private record PluginBound(PluginHandle handle, ApprovalProvider bean) implements ApprovalProvider {

        @Override
        public boolean enforcing() {
            return inPlugin(handle, bean::enforcing);
        }

        @Override
        public GateDecision decide(GateRequest request) {
            return inPlugin(handle, () -> bean.decide(request));
        }

        @Override
        public VoteCheck checkVote(HeldOperationView held, Approver approver, Vote vote) {
            return inPlugin(handle, () -> bean.checkVote(held, approver, vote));
        }

        @Override
        public RunCheck checkRun(HeldOperationView held, Effect now) {
            return inPlugin(handle, () -> bean.checkRun(held, now));
        }
    }
}
