package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.SetKind;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclSetKind.AccessRuleEntry;
import io.github.sudoitir.rahdar.system.kafka.KafkaAcls.Held;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Kafka ACLs in a set. An entry is what one principal may do to one resource or prefix, so a rule with several
 * operations is one entry. An operation the cluster has and the entry does not name is told and left as it is.
 */
@Component
@RequiredArgsConstructor
class KafkaAclSetKind implements SetKind<AccessRuleEntry> {

    private static final String OPERATIONS = "operations";
    private static final String ALLOW = "allow";
    private static final String DENY = "deny";
    private static final String LITERAL = "literal";
    private static final String PREFIXED = "prefixed";
    private static final String CLUSTER = "cluster";
    private static final String CLUSTER_NAME = "kafka-cluster";

    /** What each type of resource has, as Kafka's own tool takes it; every type also has all. */
    private static final Map<String, Set<String>> TYPES = Map.of(
            "topic",
            Set.of("read", "write", "create", "describe", "delete", "alter", "describe_configs", "alter_configs"),
            "group",
            Set.of("read", "describe", "delete", "describe_configs", "alter_configs"),
            CLUSTER,
            Set.of(
                    "create",
                    "cluster_action",
                    "describe_configs",
                    "alter_configs",
                    "idempotent_write",
                    "alter",
                    "describe"),
            "transactional_id",
            Set.of("describe", "write"),
            "delegation_token",
            Set.of("describe"),
            "user",
            Set.of("create_tokens", "describe_tokens"));

    /** A name without a space around it, which would be another principal. */
    private static final Pattern PRINCIPAL = Pattern.compile("[A-Za-z]+:\\S(.*\\S)?");

    static final String DENY_WINS = "A deny rule wins over every allow rule it covers.";

    /**
     * @param name the resource's name, or how it starts with the prefixed pattern
     * @param pattern literal when left out
     * @param permission allow when left out
     * @param host any when left out
     */
    record AccessRuleEntry(
            @NotBlank String principal,
            @NotNull String resourceType,
            @NotBlank String name,
            String pattern,
            @NotEmpty List<String> operations,
            String permission,
            String host) {

        List<Acl> acls() {
            return operations.stream().map(this::acl).distinct().toList();
        }

        Acl acl(String operation) {
            return KafkaAclAccess.normalised(new Acl(
                    principal,
                    host == null ? "*" : host,
                    operation,
                    permission == null ? ALLOW : permission,
                    resourceType,
                    pattern == null ? LITERAL : pattern,
                    name));
        }
    }

    private final KafkaAcls acls;
    private final ClusterAccessGuard access;
    private final ClusterFeatureGuard features;

    @Override
    public String section() {
        return "accessRules";
    }

    @Override
    public String noun() {
        return "access rule";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public Class<AccessRuleEntry> entryType() {
        return AccessRuleEntry.class;
    }

    @Override
    public Optional<String> system() {
        return Optional.of(KafkaModule.SYSTEM);
    }

    @Override
    public String name(AccessRuleEntry entry) {
        Acl acl = entry.acls().getFirst();
        return acl.principal() + " " + acl.permission() + " " + acl.resourceType() + " " + acl.name()
                + (PREFIXED.equals(acl.pattern()) ? " (prefix)" : "")
                + ("*".equals(acl.host()) ? "" : " from " + acl.host());
    }

    @Override
    public void check(AccessRuleEntry entry, Mistakes mistakes) {
        oneOf("pattern", entry.pattern(), Set.of(LITERAL, PREFIXED), mistakes);
        oneOf("permission", entry.permission(), Set.of(ALLOW, DENY), mistakes);
        if (!PRINCIPAL.matcher(entry.principal()).matches()) {
            mistakes.add("principal", "Write it as User:name, or User:* for everybody.");
        }
        if (entry.host() != null && entry.host().isBlank()) {
            mistakes.add("host", "It is empty. Give it an address, or * for any.");
        }
        if (!oneOf("resourceType", entry.resourceType(), TYPES.keySet(), mistakes)) {
            return;
        }
        Set<String> operations = new TreeSet<>(TYPES.get(entry.resourceType()));
        operations.add("all");
        entry.operations().forEach(operation -> oneOf(OPERATIONS, operation, operations, mistakes));
        if (CLUSTER.equals(entry.resourceType())
                && !(CLUSTER_NAME.equals(entry.name()) && !PREFIXED.equals(entry.pattern()))) {
            mistakes.add("name", "The cluster itself is " + CLUSTER_NAME + ", with the literal pattern. Write that.");
        }
    }

    private static boolean oneOf(String field, String value, Set<String> known, Mistakes mistakes) {
        if (value == null || known.contains(value)) {
            return true;
        }
        mistakes.add(field, "Use " + String.join(", ", new TreeSet<>(known)) + ".");
        return false;
    }

    @Override
    public List<Planned> plan(SetPlace place, List<Declared<AccessRuleEntry>> entries) {
        UUID clusterId = place.clusterId();
        if (!access.holds(clusterId, ResourcePermissions.ACCESS_RULE_READ)) {
            return all(
                    entries,
                    Planned.unreadable(
                            "You may not read the access rules of this cluster, so nothing is said about them.",
                            needs(ResourcePermissions.ACCESS_RULE_READ)));
        }
        boolean mayWrite = access.holds(clusterId, ResourcePermissions.ACCESS_RULE_WRITE);
        return compared(clusterId, entries).stream()
                .map(planned -> planned.needing(mayWrite, needs(ResourcePermissions.ACCESS_RULE_WRITE)))
                .toList();
    }

    private List<Planned> compared(UUID clusterId, List<Declared<AccessRuleEntry>> entries) {
        Held held;
        try {
            features.require(clusterId, ClusterFeatureIds.KAFKA_ACLS);
            held = acls.held(
                    clusterId,
                    entries.stream().flatMap(e -> e.entry().acls().stream()).toList());
        } catch (ConflictException e) {
            return all(entries, Planned.blocked(List.of(), e.getMessage()));
        } catch (BrokerConnectionException e) {
            if (e.refusedOperation()) {
                return all(entries, Planned.unknown(KafkaAcls.ACL_REFUSED));
            }
            throw e;
        }
        Set<Acl> now = new HashSet<>(held.acls());
        return entries.stream().map(e -> plan(e.entry(), now, held.truncated())).toList();
    }

    private static List<Planned> all(List<Declared<AccessRuleEntry>> entries, Planned planned) {
        return entries.stream().map(_ -> planned).toList();
    }

    private static Planned plan(AccessRuleEntry entry, Set<Acl> now, boolean truncated) {
        Set<String> declared = new TreeSet<>();
        entry.acls().forEach(acl -> declared.add(acl.operation()));
        Set<String> there = new TreeSet<>();
        Stream.concat(Stream.of("all"), KafkaAclAccess.OPERATIONS.stream())
                .filter(operation -> now.contains(entry.acl(operation)))
                .forEach(there::add);

        return compared(entry, declared, there, truncated).observing(there.toString());
    }

    private static Planned compared(AccessRuleEntry entry, Set<String> declared, Set<String> there, boolean truncated) {
        List<String> notes = new ArrayList<>();
        Set<String> others = new TreeSet<>(there);
        others.removeAll(declared);
        if (!others.isEmpty()) {
            notes.add("The cluster also has " + String.join(", ", others) + " here. A set leaves them as they are.");
        }
        if (there.containsAll(declared)) {
            return Planned.unchanged(notes);
        }
        if (truncated) {
            return Planned.unknown("The cluster has more than " + KafkaAcls.MAX_READ
                    + " ACLs on this resource type, so not all were read. Split the set, or name fewer principals.");
        }
        Set<String> after = new TreeSet<>(there);
        after.addAll(declared);
        List<Change> changes = List.of(
                new Change(OPERATIONS, there.isEmpty() ? null : String.join(", ", there), String.join(", ", after)));
        if (DENY.equals(entry.permission())) {
            notes.add(DENY_WINS);
        }
        return there.isEmpty()
                ? Planned.create(changes, notes, "access-rule.change")
                : Planned.change(changes, notes, List.of("access-rule.change"));
    }

    private static String needs(String permission) {
        return "You need " + permission + " on this cluster.";
    }
}
