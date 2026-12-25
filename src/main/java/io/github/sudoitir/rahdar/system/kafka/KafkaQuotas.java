package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.quota.ClientQuota;
import io.github.sudoitir.openbroker.kafka.quota.ClientQuotas;
import io.github.sudoitir.openbroker.kafka.quota.EffectiveQuotaChange;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntity;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntity.Part;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntityType;
import io.github.sudoitir.openbroker.kafka.quota.QuotaFilter;
import io.github.sudoitir.openbroker.kafka.quota.QuotaPreview;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.AffectedQuota;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaPage;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaPreviewView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * A Kafka cluster's client quotas, and what a change would do to the limits each client ends up with (ADR-0265). The
 * preview asks the broker to validate the change without applying it, and nothing here writes.
 */
@Service
@RequiredArgsConstructor
public class KafkaQuotas {

    /** What a default covers, in words; the cluster cannot list who that is, so no count is given. */
    static final String DEFAULT_NOTE =
            "A default also covers everyone without a quota of its own, and the cluster cannot list them.";

    /** The most quotas one list returns; past it the answer says it is cut. */
    static final int MAX_LISTED = 1000;

    /** How many other entities a preview describes in words. */
    private static final int MAX_WORDED = 5;

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;

    public QuotaPage list(UUID clusterId, String type, String name) {
        access.requireClusterOrForbid(clusterId, KafkaModule.QUOTA_READ);
        QuotaFilter filter = filter(type, name);
        List<ClientQuota> all = call(clusterId, quotas -> quotas.list(filter));
        List<QuotaView> items =
                all.stream().limit(MAX_LISTED).map(KafkaQuotas::view).toList();
        return new QuotaPage(items, all.size() > MAX_LISTED);
    }

    /** The change a request describes, checked for shape only. */
    record Change(QuotaEntity entity, Map<String, Optional<Double>> limits) {}

    public QuotaPreviewView preview(UUID clusterId, QuotaChangeRequest request) {
        return previewOf(clusterId, request).view();
    }

    /** A preview with the driver's own answer kept, for the change that applies it. */
    record Previewed(
            QuotaPreviewView view, QuotaEntity entity, Change change, QuotaPreview driver, Map<String, Double> now) {}

    /**
     * The preview every change goes through: its apply, its estimate for the gate and its release after approval.
     * It needs the write permission each time, so a reader cannot apply, and a grant withdrawn while a change was
     * held refuses its release.
     */
    Previewed previewOf(UUID clusterId, QuotaChangeRequest request) {
        access.requireClusterOrForbid(clusterId, KafkaModule.QUOTA_WRITE);
        Change change = change(request);
        QuotaPreview driver = call(clusterId, quotas -> quotas.preview(change.entity(), change.limits()));
        Map<String, Double> now = call(clusterId, quotas -> quotas.list(QuotaFilter.all())).stream()
                .filter(row -> row.entity().equals(change.entity()))
                .findFirst()
                .map(ClientQuota::limits)
                .orElse(Map.of());
        return new Previewed(view(change, driver, now), change.entity(), change, driver, now);
    }

    private static QuotaPreviewView view(Change change, QuotaPreview driver, Map<String, Double> now) {
        List<QuotaChangeRow> rows = new ArrayList<>();
        change.limits().forEach((key, value) -> {
            String error = driver.errors().stream()
                    .filter(message -> message.contains(key))
                    .findFirst()
                    .orElse(null);
            rows.add(new QuotaChangeRow(key, now.get(key), value.orElse(null), error));
        });
        List<AffectedQuota> affected = driver.affected().stream()
                .map(item -> new AffectedQuota(
                        item.entity().label(),
                        item.key(),
                        item.before().orElse(null),
                        item.after().orElse(null),
                        item.source().map(QuotaEntity::label).orElse(null)))
                .toList();
        Count count = driver.preview().estimate().count();
        Long affectedCount = null;
        String note = null;
        switch (count) {
            case Count.Exact(long value) -> affectedCount = value;
            case Count.Estimate(long value) -> affectedCount = value;
            case Count.Unavailable _ -> note = DEFAULT_NOTE;
        }
        return new QuotaPreviewView(
                rows,
                affected,
                affectedCount,
                note,
                words(change.entity(), rows, driver.affected()),
                driver.lowers(),
                driver.valid(),
                driver.errors(),
                driver.preview().etag());
    }

    private static List<String> words(
            QuotaEntity entity, List<QuotaChangeRow> rows, List<EffectiveQuotaChange> affected) {
        List<String> words = new ArrayList<>();
        String label = capitalised(entity.label());
        for (QuotaChangeRow row : rows) {
            String name = KafkaQuotaWords.name(row.key());
            if (row.after() == null) {
                words.add(removal(entity, row, name, affected));
            } else if (row.before() == null) {
                words.add(label + ": " + name + " is set to " + KafkaQuotaWords.value(row.key(), row.after()) + ".");
            } else {
                words.add(label + ": " + name + " goes from " + KafkaQuotaWords.value(row.key(), row.before()) + " to "
                        + KafkaQuotaWords.value(row.key(), row.after()) + ".");
            }
        }
        affected.stream()
                .filter(item -> !item.entity().equals(entity))
                .limit(MAX_WORDED)
                .forEach(item -> words.add(capitalised(item.entity().label()) + ": "
                        + KafkaQuotaWords.name(item.key()) + " goes from "
                        + KafkaQuotaWords.value(item.key(), item.before().orElse(null)) + " to "
                        + KafkaQuotaWords.value(item.key(), item.after().orElse(null)) + "."));
        return words;
    }

    /**
     * What removing a limit leaves, from the limit the entity ends up with: another rule's (a default, or a broader
     * entity), or none. It is not "unthrottled" while a default still holds it.
     */
    private static String removal(
            QuotaEntity entity, QuotaChangeRow row, String name, List<EffectiveQuotaChange> affected) {
        return affected.stream()
                .filter(item -> item.entity().equals(entity) && item.key().equals(row.key()))
                .findFirst()
                .filter(item -> item.after().isPresent())
                .map(item -> "Removing " + name + ": " + entity.label() + " falls back to "
                        + item.source().map(QuotaEntity::label).orElse("another rule") + ", "
                        + KafkaQuotaWords.value(row.key(), item.after().get()) + " (was "
                        + KafkaQuotaWords.value(row.key(), item.before().orElse(null)) + ").")
                .orElse("Removing " + name + " leaves " + entity.label() + " unthrottled by it.");
    }

    private static String capitalised(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    static QuotaView view(ClientQuota quota) {
        return new QuotaView(parts(quota.entity()), quota.entity().label(), new TreeMap<>(quota.limits()));
    }

    static List<EntityPart> parts(QuotaEntity entity) {
        return entity.parts().stream()
                .map(part -> new EntityPart(part.type().kafkaName(), part.name().orElse(null)))
                .toList();
    }

    static Change change(QuotaChangeRequest request) {
        Map<String, Optional<Double>> limits = new LinkedHashMap<>();
        Map<String, Double> set = request.set() == null ? Map.of() : request.set();
        set.forEach((key, value) -> {
            if (value == null || value < 0 || value.isNaN() || value.isInfinite()) {
                throw new IllegalArgumentException("The limit " + key + " is a number of zero or more.");
            }
            limits.put(key, Optional.of(value));
        });
        for (String key : request.remove() == null ? List.<String>of() : request.remove()) {
            if (limits.containsKey(key)) {
                throw new IllegalArgumentException("A limit is set or removed, not both: " + key + ".");
            }
            limits.put(key, Optional.empty());
        }
        if (limits.isEmpty()) {
            throw new IllegalArgumentException("A quota change sets or removes at least one limit.");
        }
        return new Change(entity(request.entity()), limits);
    }

    /**
     * A refusal in plain words, leading with what was asked in the units the tables use ("The Kafka cluster refused a
     * producer byte rate of 512 KiB/s for user app: the entity is being deleted"), and the cause after it with the
     * raw key and byte counts put in those words.
     */
    static String refusal(Change change, String cause) {
        List<String> asked = new ArrayList<>();
        Map<String, Double> numbers = new LinkedHashMap<>();
        change.limits().forEach((key, value) -> {
            String name = KafkaQuotaWords.name(key);
            if (value.isPresent()) {
                asked.add("a " + name + " of " + KafkaQuotaWords.value(key, value.get()));
                numbers.put(key, value.get());
            } else {
                asked.add("removing the " + name);
            }
        });
        String said = cause == null ? "" : SecretRedactor.redact(cause.strip());
        for (Map.Entry<String, Double> n : numbers.entrySet()) {
            said = said.replace(n.getKey() + ": ", "")
                    .replace(
                            BigDecimal.valueOf(n.getValue()).toBigInteger() + " bytes per second",
                            KafkaQuotaWords.value(n.getKey(), n.getValue()))
                    .replace("the broker refused " + KafkaQuotaWords.value(n.getKey(), n.getValue()) + ": ", "");
        }
        return "The Kafka cluster refused " + String.join(" and ", asked) + " for "
                + change.entity().label() + (said.isEmpty() ? "." : ": " + said);
    }

    /** The words a preview uses for the entity, which an MCP caller confirms with. */
    public static String label(List<EntityPart> parts) {
        return entity(parts).label();
    }

    static QuotaEntity entity(List<EntityPart> parts) {
        if (parts == null || parts.isEmpty()) {
            throw new IllegalArgumentException("A quota entity names a user, a client id or an IP.");
        }
        try {
            return new QuotaEntity(parts.stream()
                    .map(part -> new Part(
                            type(part.type()),
                            part.name() == null || part.name().isEmpty() ? Optional.empty() : Optional.of(part.name())))
                    .toList());
        } catch (NullPointerException e) {
            throw new IllegalArgumentException("A quota entity part has a type: user, client-id or ip.", e);
        }
    }

    static QuotaEntityType type(String name) {
        for (QuotaEntityType type : QuotaEntityType.values()) {
            if (type.kafkaName().equals(name)) {
                return type;
            }
        }
        throw new IllegalArgumentException("A quota entity type is user, client-id or ip, not " + name + ".");
    }

    private static QuotaFilter filter(String type, String name) {
        if (type == null || type.isBlank()) {
            if (name != null && !name.isBlank()) {
                throw new IllegalArgumentException("A name filter needs a type.");
            }
            return QuotaFilter.all();
        }
        return name == null || name.isBlank() ? QuotaFilter.of(type(type)) : QuotaFilter.of(type(type), name);
    }

    /** The cluster's quotas, after refusing one that cannot serve them. */
    ClientQuotas open(UUID clusterId) {
        ClusterConnection connection = gateway.cluster(clusterId);
        ClientQuotas quotas = connection
                .unwrap(ClientQuotas.class)
                .orElseThrow(() ->
                        new ConflictException(KafkaProblems.QUOTAS_UNAVAILABLE, "This system has no client quotas."));
        Assessment assessment = quotas.capability();
        if (assessment.status() == Assessment.Status.UNAVAILABLE) {
            throw new ConflictException(KafkaProblems.QUOTAS_UNAVAILABLE, assessment.reason());
        }
        return quotas;
    }

    /** The call that writes: opening the quotas fails as a read, before anything is sent. */
    <T> T change(UUID clusterId, Function<ClientQuotas, T> call) {
        ClientQuotas quotas = KafkaFailures.call(() -> open(clusterId));
        return KafkaFailures.change(() -> call.apply(quotas));
    }

    <T> T call(UUID clusterId, Function<ClientQuotas, T> call) {
        try {
            return call.apply(open(clusterId));
        } catch (BrokerException e) {
            throw KafkaFailures.translate(e);
        }
    }
}
