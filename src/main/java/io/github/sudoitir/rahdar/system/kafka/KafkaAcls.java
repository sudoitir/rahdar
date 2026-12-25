package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.EffectiveAccess;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * A Kafka cluster's ACLs, and what a change would do to who may do what (ADR-0216). A preview reads only the ACLs
 * that decide the access it shows, not the cluster's whole set.
 */
@Service
@RequiredArgsConstructor
public class KafkaAcls {

    /**
     * What a cluster that lost its authorizer after the ledger last read it says. The ledger hides ACLs on a cluster
     * with none (capability {@code kafka.authorizer}), so this is only the answer to a call that raced it.
     */
    static final String ACL_REFUSED =
            "Kafka refused the read: the account needs the Describe operation on the Cluster resource to list ACLs.";

    static final String NO_AUTHORIZER =
            "The cluster has no authorizer configured, so it enforces no ACLs and none can be added.";

    private static final String SECURITY_DISABLED = "SecurityDisabledException";

    /** The most covered resources one rule of a preview lists access for. */
    private static final int MAX_COVERED = 100;

    /** The size of each page a preview reads in. */
    private static final int ALL_PAGE = 500;

    /** The most ACLs one preview reads; past it the preview says its answer is partial. */
    static final int MAX_READ = 20_000;

    /** The most ACLs one change may name. */
    static final int MAX_CHANGES = 1_000;

    /** Past this many principals on a type, every rule on the type is read once instead of principal by principal. */
    static final int MAX_PRINCIPAL_READS = 10;

    private static final String PRINCIPAL = "principal";

    private static final String RESOURCE_TYPE = "resource_type";

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;

    public CursorPage<Acl> list(UUID clusterId, String principal, String resource, String cursor, Integer size) {
        int pageSize = CursorPage.size(size);
        access.requireClusterOrForbid(clusterId, ResourcePermissions.ACCESS_RULE_READ);
        Map<String, String> selector = new LinkedHashMap<>();
        if (principal != null && !principal.isBlank()) {
            selector.put(PRINCIPAL, principal);
        }
        if (resource != null && !resource.isBlank()) {
            selector.put("resource_name", resource);
        }
        ResourceQuery query = ResourceQuery.of(KafkaKinds.ACL).where(selector).limit(pageSize);
        if (cursor != null && !cursor.isBlank()) {
            query = query.continueFrom(cursor);
        }
        try {
            ResourcePage page = KafkaGroups.read(gateway.cluster(clusterId), query);
            return CursorPage.of(
                    page.items().stream().map(KafkaAcls::acl).toList(),
                    pageSize,
                    page.continueToken().orElse(null));
        } catch (RuntimeException e) {
            if (noAuthorizer(e)) {
                throw new ConflictException(KafkaProblems.ACLS_UNAVAILABLE, NO_AUTHORIZER);
            }
            if (e instanceof BrokerConnectionException refused && refused.kind() == Kind.NOT_AUTHORIZED) {
                throw new KafkaProblemException(KafkaProblems.KAFKA_ACL_REFUSED, ACL_REFUSED, refused);
            }
            throw e;
        }
    }

    /** The ACLs a read found, and whether the cap cut it short. */
    record Held(List<Acl> acls, boolean truncated) {}

    /**
     * The ACLs that decide who may do what for a change: for a rule on one principal and one literal name, every
     * rule of that principal and of the wildcard principal on the resource type; for a prefixed rule, a literal
     * {@code *} or the wildcard principal, every rule on the type. Never the whole cluster, and never more than
     * {@link #MAX_READ}.
     */
    Held held(UUID clusterId, List<Acl> changes) {
        Set<Map<String, String>> scopes = new LinkedHashSet<>();
        Map<String, Set<String>> principals = new LinkedHashMap<>();
        changes.forEach(c -> principals
                .computeIfAbsent(c.resourceType(), t -> new LinkedHashSet<>())
                .add(c.principal()));
        for (Acl change : changes) {
            String type = change.resourceType();
            boolean broad = principals.get(type).size() > MAX_PRINCIPAL_READS
                    || "prefixed".equals(change.pattern())
                    || "*".equals(change.name())
                    || KafkaAclAccess.WILDCARD_PRINCIPAL.equals(change.principal());
            if (broad) {
                scopes.add(Map.of(RESOURCE_TYPE, type));
            } else {
                scopes.add(Map.of(PRINCIPAL, change.principal(), RESOURCE_TYPE, type));
                scopes.add(Map.of(PRINCIPAL, KafkaAclAccess.WILDCARD_PRINCIPAL, RESOURCE_TYPE, type));
            }
        }
        try {
            Set<Acl> found = new LinkedHashSet<>();
            boolean truncated = false;
            for (Map<String, String> scope : scopes) {
                Optional<String> next = Optional.empty();
                do {
                    ResourceQuery query =
                            ResourceQuery.of(KafkaKinds.ACL).where(scope).limit(ALL_PAGE);
                    ResourcePage page = KafkaGroups.read(
                            gateway.cluster(clusterId),
                            next.map(query::continueFrom).orElse(query));
                    page.items().stream().map(KafkaAcls::acl).forEach(found::add);
                    next = page.continueToken();
                    if (found.size() >= MAX_READ && next.isPresent()) {
                        truncated = true;
                        next = Optional.empty();
                    }
                } while (next.isPresent());
            }
            return new Held(List.copyOf(found), truncated);
        } catch (RuntimeException e) {
            if (noAuthorizer(e)) {
                throw new ConflictException(KafkaProblems.ACLS_UNAVAILABLE, NO_AUTHORIZER);
            }
            throw e;
        }
    }

    public AclPreview preview(UUID clusterId, AclChangeRequest request) {
        access.requireClusterOrForbid(clusterId, ResourcePermissions.ACCESS_RULE_WRITE);
        List<Acl> add = normalised(request.add());
        List<Acl> remove = normalised(request.remove());
        if (add.size() + remove.size() > MAX_CHANGES) {
            throw new IllegalArgumentException("Change at most " + MAX_CHANGES + " ACLs at a time.");
        }
        if (add.stream().anyMatch(remove::contains)) {
            // They are added first and removed last, so the rule would be gone although it was asked for.
            throw new IllegalArgumentException("The same ACL cannot be both added and removed.");
        }
        Held held = held(clusterId, concat(add, remove));
        List<Acl> before = held.acls();
        Set<Acl> state = new LinkedHashSet<>(before);
        state.removeAll(remove);
        state.addAll(add);
        List<Acl> after = List.copyOf(state);
        int added =
                (int) add.stream().filter(a -> !before.contains(a)).distinct().count();
        int removed = (int) remove.stream().filter(before::contains).distinct().count();

        List<EffectiveAccess> effective = new ArrayList<>();
        List<String> losses = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        AccessWork work = new AccessWork(before, after, effective, losses, notes, new LinkedHashSet<>());
        noteLimits(add, remove, held, added, removed, notes);
        for (Acl change : concat(add, remove)) {
            consider(change, work);
        }
        List<String> key = new ArrayList<>(
                new TreeSet<>(before.stream().map(KafkaAcls::key).toList()));
        return new AclPreview(
                effective,
                losses.stream().distinct().toList(),
                notes.stream().distinct().toList(),
                added,
                removed,
                KafkaEtags.of(key));
    }

    static ResourceId id(Acl a) {
        return new ResourceId(
                KafkaKinds.ACL,
                ResourcePath.of(
                        a.principal(),
                        a.host(),
                        a.operation(),
                        a.permission(),
                        a.resourceType(),
                        a.pattern(),
                        a.name()));
    }

    static List<Acl> normalised(List<Acl> acls) {
        if (acls != null && acls.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("An ACL in the list is empty.");
        }
        return acls == null
                ? List.of()
                : acls.stream().map(KafkaAclAccess::normalised).distinct().toList();
    }

    private static Acl acl(Resource resource) {
        List<String> p = resource.id().path().segments();
        return new Acl(p.get(0), p.get(1), p.get(2), p.get(3), p.get(4), p.get(5), p.get(6));
    }

    private static String key(Acl a) {
        return id(a).format();
    }

    private static List<Acl> concat(List<Acl> a, List<Acl> b) {
        List<Acl> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static List<String> upper(Set<String> operations) {
        return operations.stream().map(o -> o.toUpperCase(Locale.ROOT)).toList();
    }

    /** The lists a preview fills as it walks the resources a change covers. */
    private record AccessWork(
            List<Acl> before,
            List<Acl> after,
            List<EffectiveAccess> effective,
            List<String> losses,
            List<String> notes,
            Set<String> seen) {}

    private static void consider(Acl change, AccessWork work) {
        String type = change.resourceType();
        List<String> covered = covered(change, work.before(), work.after());
        if (covered.size() > MAX_COVERED) {
            work.notes()
                    .add("Access is shown for " + MAX_COVERED + " of the " + covered.size()
                            + " resources that the rule on " + type + " " + change.name() + " covers.");
            covered = covered.subList(0, MAX_COVERED);
        }
        boolean gone = work.before().contains(change) && !work.after().contains(change);
        for (String name : covered) {
            for (String principal : principals(change, work.before(), work.after())) {
                if (work.seen().add(principal + "|" + type + "|" + name)) {
                    accessOf(principal, type, name, work);
                }
                // For every rule removed, not only the first on a resource: each can give or keep other access.
                if (gone) {
                    work.notes().addAll(KafkaAclAccess.explainRemoval(change, work.after(), principal, type, name));
                }
            }
        }
    }

    private static void noteLimits(
            List<Acl> add, List<Acl> remove, Held held, int added, int removed, List<String> notes) {
        if (concat(add, remove).stream().anyMatch(a -> !"*".equals(a.host()))) {
            notes.add("Hosts are not evaluated: access is shown for a client on any host.");
        }
        if (held.truncated()) {
            notes.add("The cluster has more than " + MAX_READ + " ACLs on these resource types, so only the first "
                    + MAX_READ + " were read and the access shown may be incomplete.");
        }
        if (added == 0 && removed == 0) {
            notes.add("Nothing changes: the ACLs to add exist and the ACLs to remove do not.");
            return;
        }
        if (added < add.size()) {
            notes.add("ACLs to add that exist already: " + (add.size() - added) + " of " + add.size() + ".");
        }
        if (removed < remove.size()) {
            notes.add("ACLs to remove that do not exist: " + (remove.size() - removed) + " of " + remove.size() + ".");
        }
    }

    /** What the principal may do to one resource before and after, its losses and the deny rules that win. */
    private static void accessOf(String principal, String type, String name, AccessWork work) {
        Set<String> was = KafkaAclAccess.allowed(work.before(), principal, type, name);
        Set<String> will = KafkaAclAccess.allowed(work.after(), principal, type, name);
        work.effective().add(new EffectiveAccess(principal, type, name, upper(was), upper(will)));
        was.stream()
                .filter(op -> !will.contains(op))
                .forEach(op -> work.losses()
                        .add(principal + " loses " + op.toUpperCase(Locale.ROOT) + " on " + type + " " + name));
        for (String op : KafkaAclAccess.OPERATIONS) {
            if (KafkaAclAccess.denied(work.after(), principal, type, name, op)
                    && KafkaAclAccess.allows(work.after(), principal, type, name, op)) {
                work.notes()
                        .add("A deny rule wins for " + principal + " on " + type + " " + name + " "
                                + op.toUpperCase(Locale.ROOT) + ", although an allow rule also covers it.");
            }
        }
    }

    /**
     * The resource names a change affects: its own, and, for a prefixed rule or a literal {@code *}, every resource of
     * the type that other rules name and the rule covers. A rule on a prefix changes what each of those is allowed,
     * so a deny on {@code orders-} must list the grants lost on {@code orders-eu} and {@code orders-us}, not only on
     * a resource called {@code orders-}.
     */
    private static List<String> covered(Acl change, List<Acl> before, List<Acl> after) {
        boolean prefixed = "prefixed".equals(change.pattern());
        boolean everything = !prefixed && "*".equals(change.name());
        Set<String> names = new LinkedHashSet<>();
        names.add(change.name());
        if (prefixed || everything) {
            for (List<Acl> state : List.of(before, after)) {
                for (Acl other : state) {
                    if (other.resourceType().equals(change.resourceType())
                            && !"*".equals(other.name())
                            && (everything || other.name().startsWith(change.name()))) {
                        names.add(other.name());
                    }
                }
            }
        }
        return List.copyOf(names);
    }

    /** The principal of a change; for the wildcard principal, every principal with a rule on that resource type. */
    private static Set<String> principals(Acl change, List<Acl> before, List<Acl> after) {
        Set<String> out = new LinkedHashSet<>();
        out.add(change.principal());
        if (KafkaAclAccess.WILDCARD_PRINCIPAL.equals(change.principal())) {
            for (List<Acl> state : List.of(before, after)) {
                state.stream()
                        .filter(a -> a.resourceType().equals(change.resourceType()))
                        .forEach(a -> out.add(a.principal()));
            }
        }
        return out;
    }

    static boolean noAuthorizer(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof BrokerException b
                    && SECURITY_DISABLED.equals(b.info().metadata().get("kafka.code"))) {
                return true;
            }
            if (t.getClass().getSimpleName().equals(SECURITY_DISABLED)) {
                return true;
            }
        }
        return false;
    }
}
