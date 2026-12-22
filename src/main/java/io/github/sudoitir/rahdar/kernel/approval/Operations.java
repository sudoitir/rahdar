package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Filter;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Readable;
import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Row;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The operations as the current user may read them. Their own are always theirs to read, and with an API token those
 * made with that token. Anyone else's needs the
 * permission its scope's held requests need: reading the cluster, or administering users for an installation-wide one.
 * To anyone else it does not exist.
 */
@Component
public class Operations {

    /** How many audit events an operation's page lists. */
    static final int MAX_STEPS = 200;

    private final OperationStore store;
    private final Approvals approvals;
    private final PermissionResolver permissions;

    Operations(OperationStore store, Approvals approvals, PermissionResolver permissions) {
        this.store = store;
        this.approvals = approvals;
        this.permissions = permissions;
    }

    /** Whose operations a list shows. */
    public enum Scope {
        MINE,
        /** The current user's own, and everyone's they may read. */
        ALL
    }

    /** One operation in a list. {@code held} says it was held for approval first. */
    public record Summary(
            UUID id,
            String type,
            String summary,
            OperationState state,
            OperationOrigin origin,
            String username,
            String tokenName,
            UUID clusterId,
            Instant askedAt,
            Instant endedAt,
            Long affected,
            String error,
            boolean held) {}

    /** One step of an operation: an audit event it wrote. */
    public record Step(
            long id,
            Instant at,
            String action,
            String targetType,
            String targetName,
            UUID clusterId,
            String outcome,
            Long affected,
            String error) {}

    /** One operation in full. {@code approval} says which policy let it through, when one did. */
    public record Detail(
            Summary operation,
            int typeVersion,
            List<DisplayRow> display,
            Map<String, String> approval,
            WayBack wayBack,
            List<Step> steps,
            boolean mine) {}

    /** The operation that puts back what this one changed; no type when nothing can be put back. */
    public record WayBack(String type, Map<String, Object> input, String note) {}

    public record Page(List<Summary> items, UUID next) {}

    public Page list(
            Scope scope, UUID clusterId, String type, Collection<OperationState> states, UUID before, int limit) {
        RahdarPrincipal me = principal();
        Readable readable = scope == Scope.MINE
                ? new Readable(me.userId(), tokenOf(me), true, List.of(), false)
                : new Readable(
                        me.userId(),
                        tokenOf(me),
                        false,
                        store.clusters().stream()
                                .filter(id -> permissions.can(me, id, Permissions.CLUSTER_READ))
                                .toList(),
                        permissions.can(me, null, Permissions.USER_ADMIN));
        List<Row> rows = store.list(readable, new Filter(clusterId, type, states), before, limit + 1);
        boolean more = rows.size() > limit;
        List<Row> page = more ? rows.subList(0, limit) : rows;
        return new Page(
                page.stream().map(Operations::summary).toList(),
                more ? page.getLast().id() : null);
    }

    public Detail get(UUID id) {
        RahdarPrincipal me = principal();
        Row row = store.get(id).orElseThrow(() -> new NotFoundException("Operation", id));
        // An API token may be narrower than its owner, so it owns only what was done with it.
        boolean mine = me.userId().equals(row.userId())
                && (tokenOf(me) == null || tokenOf(me).equals(row.tokenId()));
        if (!mine) {
            requireReadable(me, row);
        }
        List<Step> steps = store.steps(id, MAX_STEPS).stream()
                .map(s -> new Step(
                        s.id(),
                        s.at(),
                        s.action(),
                        s.targetType(),
                        s.targetName(),
                        s.clusterId(),
                        s.outcome(),
                        s.affected(),
                        s.error()))
                .toList();
        return new Detail(
                summary(row), row.typeVersion(), row.display(), row.approval(), wayBack(row.wayBack()), steps, mine);
    }

    private void requireReadable(RahdarPrincipal me, Row row) {
        boolean installation = row.clusterId() == null || !store.clusters().contains(row.clusterId());
        boolean readable = installation
                ? permissions.can(me, null, Permissions.USER_ADMIN)
                : permissions.can(me, row.clusterId(), Permissions.CLUSTER_READ);
        if (readable) {
            return;
        }
        if (row.held() && tokenOf(me) == null) {
            // An approver reads what they decide, wherever it acts; only a person approves.
            approvals.requireVisible(me, row.id());
            return;
        }
        throw new NotFoundException("Operation", row.id());
    }

    private static WayBack wayBack(OperationStore.WayBackRow row) {
        return row == null ? null : new WayBack(row.type(), row.input(), row.note());
    }

    private static Summary summary(Row row) {
        return new Summary(
                row.id(),
                row.type(),
                row.summary(),
                row.state(),
                row.origin(),
                row.username(),
                row.tokenName(),
                row.clusterId(),
                row.askedAt(),
                row.endedAt(),
                row.affected(),
                row.error(),
                row.held());
    }

    /** The API token the caller came in with, or null for a session. */
    private static UUID tokenOf(RahdarPrincipal me) {
        return me instanceof TokenPrincipal token ? token.tokenId() : null;
    }

    private static RahdarPrincipal principal() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof RahdarPrincipal principal) || principal.userId() == null) {
            throw new AccessDeniedException("Sign in to see operations.");
        }
        return principal;
    }
}
