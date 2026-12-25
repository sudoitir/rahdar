package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.Planned.State;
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
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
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
    private static final Set<String> TYPES =
            Set.of("topic", "group", "cluster", "transactional_id", "delegation_token", "user");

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
        boolean known = oneOf("resourceType", entry.resourceType(), TYPES, mistakes);
        known &= oneOf("pattern", entry.pattern(), Set.of(LITERAL, PREFIXED), mistakes);
        known &= oneOf("permission", entry.permission(), Set.of(ALLOW, DENY), mistakes);
        Set<String> operations = new TreeSet<>(KafkaAclAccess.OPERATIONS);
        operations.add("all");
        for (String operation : entry.operations()) {
            known &= oneOf(OPERATIONS, operation, operations, mistakes);
        }
        if (known) {
            try {
                entry.acls();
            } catch (IllegalArgumentException _) {
                mistakes.add(
                        null,
                        "Kafka has no such rule. Write the principal as User:name, and check that the resource type has"
                                + " these operations and this name.");
            }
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
                    Planned.forbidden(
                            List.of(),
                            "You may not read the access rules of this cluster. Ask for "
                                    + ResourcePermissions.ACCESS_RULE_READ + "."));
        }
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
        boolean mayWrite = access.holds(clusterId, ResourcePermissions.ACCESS_RULE_WRITE);
        return entries.stream()
                .map(e -> plan(e.entry(), now, held.truncated(), mayWrite))
                .toList();
    }

    private static List<Planned> all(List<Declared<AccessRuleEntry>> entries, Planned planned) {
        return entries.stream().map(_ -> planned).toList();
    }

    private static Planned plan(AccessRuleEntry entry, Set<Acl> now, boolean truncated, boolean mayWrite) {
        Set<String> declared = new TreeSet<>();
        entry.acls().forEach(acl -> declared.add(acl.operation()));
        Set<String> there = new TreeSet<>();
        Stream.concat(Stream.of("all"), KafkaAclAccess.OPERATIONS.stream())
                .filter(operation -> now.contains(entry.acl(operation)))
                .forEach(there::add);

        List<String> notes = new ArrayList<>();
        Set<String> others = new TreeSet<>(there);
        others.removeAll(declared);
        if (!others.isEmpty()) {
            notes.add("The cluster also has " + String.join(", ", others) + " here. A set leaves them as they are.");
        }
        if (there.containsAll(declared)) {
            return new Planned(State.UNCHANGED, List.of(), null, notes, List.of(), null);
        }
        if (truncated) {
            return Planned.unknown("The cluster has more than " + KafkaAcls.MAX_READ
                    + " ACLs on this resource type, so not all were read. Split the set, or name fewer principals.");
        }
        Set<String> after = new TreeSet<>(there);
        after.addAll(declared);
        List<Change> changes = List.of(
                new Change(OPERATIONS, there.isEmpty() ? null : String.join(", ", there), String.join(", ", after)));
        if (!mayWrite) {
            return Planned.forbidden(
                    changes, "You need " + ResourcePermissions.ACCESS_RULE_WRITE + " on this cluster.");
        }
        if (DENY.equals(entry.permission())) {
            notes.add(DENY_WINS);
        }
        return there.isEmpty()
                ? Planned.create(changes, notes, "access-rule.change")
                : Planned.change(changes, notes, List.of("access-rule.change"));
    }
}
