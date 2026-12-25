package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.quota.ClientQuota;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntity;
import io.github.sudoitir.openbroker.kafka.quota.QuotaFilter;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.SetKind;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaSetKind.QuotaEntry;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import jakarta.validation.constraints.NotEmpty;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.common.quota.ClientQuotaAlteration;
import org.apache.kafka.common.quota.ClientQuotaEntity;
import org.springframework.stereotype.Component;

/** Kafka client quotas in a set. */
@Component
@RequiredArgsConstructor
class KafkaQuotaSetKind implements SetKind<QuotaEntry> {

    private static final String LIMITS = "limits.";
    private static final String OPERATION = "kafka.client-quota.change";
    private static final String IP = "ip";

    /** The word for everyone without a quota of their own, as Kafka's own tools print it. */
    static final String DEFAULT = "<default>";

    private static final Set<String> ENTITY = Set.of("user", "client-id", IP);
    private static final Set<String> IP_LIMITS = Set.of("connection_creation_rate");
    private static final Set<String> CLIENT_LIMITS =
            Set.of("producer_byte_rate", "consumer_byte_rate", "request_percentage", "controller_mutation_rate");

    /**
     * @param entity a user, a client id or both, or an IP address, by name; the default is {@link #DEFAULT}
     * @param limits a null value takes the limit away
     */
    record QuotaEntry(
            @NotEmpty Map<String, String> entity, @NotEmpty Map<String, Double> limits) {

        QuotaEntity of() {
            return KafkaQuotas.entity(new TreeMap<>(named())
                    .descendingMap().entrySet().stream()
                            .map(part -> new EntityPart(part.getKey(), part.getValue()))
                            .toList());
        }

        /** The entity as Kafka names it, where null is the default. */
        Map<String, String> named() {
            Map<String, String> named = new HashMap<>();
            entity.forEach((type, name) -> named.put(type, DEFAULT.equals(name) ? null : name));
            return named;
        }
    }

    private final KafkaQuotas quotas;
    private final KafkaTopicBatches batches;
    private final ClusterAccessGuard access;
    private final ClusterFeatureGuard features;

    @Override
    public String section() {
        return "quotas";
    }

    @Override
    public String noun() {
        return "quota";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public Class<QuotaEntry> entryType() {
        return QuotaEntry.class;
    }

    @Override
    public Optional<String> system() {
        return Optional.of(KafkaModule.SYSTEM);
    }

    @Override
    public String name(QuotaEntry entry) {
        return entry.of().label();
    }

    @Override
    public void check(QuotaEntry entry, Mistakes mistakes) {
        entry.entity().forEach((type, name) -> {
            if (!ENTITY.contains(type)) {
                mistakes.add("entity." + type, "Use user, client-id or ip.");
            } else if (name == null || name.isBlank()) {
                mistakes.add("entity." + type, "It is empty. Give it a name, or " + DEFAULT + " for the default.");
            }
        });
        boolean ip = entry.entity().containsKey(IP);
        if (ip && entry.entity().size() > 1) {
            mistakes.add("entity", "An IP address has quotas of its own. Declare it apart from a user or client id.");
        }
        Set<String> known = ip ? IP_LIMITS : CLIENT_LIMITS;
        entry.limits().forEach((key, value) -> {
            if (!known.contains(key)) {
                mistakes.add(
                        LIMITS + key,
                        "There is no such limit here. Use " + String.join(", ", new TreeSet<>(known)) + ".");
            } else if (value != null && value < 0) {
                mistakes.add(LIMITS + key, "It must be zero or more.");
            }
        });
    }

    @Override
    public List<Planned> plan(SetPlace place, List<Declared<QuotaEntry>> entries) {
        UUID clusterId = place.clusterId();
        if (!access.holds(clusterId, KafkaModule.QUOTA_READ)) {
            return all(
                    entries,
                    Planned.unreadable(
                            "You may not read the quotas of this cluster, so nothing is said about them.",
                            needs(KafkaModule.QUOTA_READ)));
        }
        boolean mayWrite = access.holds(clusterId, KafkaModule.QUOTA_WRITE);
        return compared(clusterId, entries, mayWrite).stream()
                .map(planned -> planned.needing(mayWrite, needs(KafkaModule.QUOTA_WRITE)))
                .toList();
    }

    private List<Planned> compared(UUID clusterId, List<Declared<QuotaEntry>> entries, boolean mayWrite) {
        Map<QuotaEntity, Map<String, Double>> now;
        try {
            now = quotas.call(clusterId, client -> client.list(QuotaFilter.all())).stream()
                    .collect(Collectors.toMap(ClientQuota::entity, ClientQuota::limits));
        } catch (ConflictException e) {
            return all(entries, Planned.blocked(List.of(), e.getMessage()));
        }
        String unavailable = unavailable(clusterId);

        List<Planned> planned = new ArrayList<>();
        Map<ClientQuotaEntity, Integer> asked = new HashMap<>();
        List<ClientQuotaAlteration> alterations = new ArrayList<>();
        for (Declared<QuotaEntry> declared : entries) {
            QuotaEntity entity = declared.entry().of();
            Map<String, Double> limits = now.getOrDefault(entity, Map.of());
            List<Change> changes = new ArrayList<>();
            List<ClientQuotaAlteration.Op> ops = new ArrayList<>();
            new TreeMap<>(declared.entry().limits()).forEach((key, value) -> {
                Double before = limits.get(key);
                if (value == null ? before != null : !value.equals(before)) {
                    changes.add(new Change(LIMITS + key, shown(before), shown(value)));
                    ops.add(new ClientQuotaAlteration.Op(key, value));
                }
            });
            Planned plan;
            if (changes.isEmpty()) {
                plan = Planned.unchanged(List.of());
            } else if (unavailable != null) {
                plan = Planned.blocked(changes, unavailable);
            } else {
                List<String> notes = entity.touchesDefault() ? List.of(KafkaQuotas.DEFAULT_NOTE) : List.of();
                plan = limits.isEmpty()
                        ? Planned.create(changes, notes, OPERATION)
                        : Planned.change(changes, notes, List.of(OPERATION));
                ClientQuotaEntity target =
                        new ClientQuotaEntity(declared.entry().named());
                asked.put(target, planned.size());
                alterations.add(new ClientQuotaAlteration(target, ops));
            }
            planned.add(plan.observing(new TreeMap<>(limits).toString()));
        }
        batches.refusedQuotas(clusterId, alterations).forEach((entity, refusal) -> {
            int at = asked.get(entity);
            Planned open = planned.get(at);
            planned.set(
                    at,
                    Planned.blocked(open.changes(), refusal.to(mayWrite, _ -> false))
                            .observing(open.observed()));
        });
        return planned;
    }

    private static String needs(String permission) {
        return "You need " + permission + " on this cluster.";
    }

    private static List<Planned> all(List<Declared<QuotaEntry>> entries, Planned planned) {
        return entries.stream().map(_ -> planned).toList();
    }

    private String unavailable(UUID clusterId) {
        try {
            features.require(clusterId, ClusterFeatureIds.KAFKA_QUOTAS_MANAGE);
            return null;
        } catch (ConflictException e) {
            return e.getMessage();
        }
    }

    private static String shown(Double limit) {
        return limit == null
                ? null
                : BigDecimal.valueOf(limit).stripTrailingZeros().toPlainString();
    }
}
