package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.SetKind;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard.Requirement;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException.Violation;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules.Rules;
import io.github.sudoitir.rahdar.system.kafka.KafkaAdminReads.Setting;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicBatches.Answer;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicBatches.Refusal;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicBatches.Topic;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.CreateRequest;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicSetKind.TopicEntry;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigSource;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.stereotype.Component;

/** Kafka topics in a set: their partitions, replication factor and settings. */
@Component
@RequiredArgsConstructor
class KafkaTopicSetKind implements SetKind<TopicEntry> {

    private static final String PARTITIONS = "partitions";
    private static final String REPLICATION = "replicationFactor";
    private static final String SETTINGS = "settings.";

    static final String MORE_PARTITIONS =
            "Records with the same key may then go to another partition, and the number cannot be lowered again.";
    static final String NOT_YOURS_TO_CHECK =
            "The cluster is asked whether it would create the topic only for somebody who" + " may create it.";
    private static final String UNREADABLE = "You may not read this topic, so nothing is said about it.";
    private static final String HIDDEN = "The cluster's account may not describe this topic, so it is not known whether"
            + " it exists. Grant the account Describe on it.";
    private static final String HIDDEN_SETTINGS =
            "The cluster's account may not read this topic's settings. Grant the" + " account DescribeConfigs on it.";

    /**
     * @param partitions left out, the cluster's default for a new topic, and not compared for one that exists
     * @param settings a null value takes away the topic's own value
     */
    record TopicEntry(
            @NotNull @Pattern(
                    regexp = "(?!\\.{1,2}$)[a-zA-Z0-9._-]{1,249}",
                    message = "must be up to 249 letters, digits, dots, underscores and hyphens")
            String name,

            @Min(1) @Max(100_000) Integer partitions,
            @Min(1) @Max(100) Integer replicationFactor,
            Map<String, String> settings) {

        Map<String, String> declared() {
            return settings == null ? Map.of() : new TreeMap<>(settings);
        }

        CreateRequest request() {
            Map<String, String> set = new TreeMap<>();
            declared().forEach((key, value) -> {
                if (value != null) {
                    set.put(key, value);
                }
            });
            return new CreateRequest(name, partitions, replicationFactor, set, null);
        }
    }

    private final KafkaTopicBatches batches;
    private final ClusterAccessGuard access;
    private final ClusterFeatureGuard features;
    private final CreationRules rules;

    @Override
    public String section() {
        return "topics";
    }

    @Override
    public String noun() {
        return "topic";
    }

    @Override
    public int order() {
        return 20;
    }

    /** As many as Kafka is asked about in one request. */
    @Override
    public int together() {
        return KafkaTopicBatches.AT_ONCE;
    }

    @Override
    public Class<TopicEntry> entryType() {
        return TopicEntry.class;
    }

    @Override
    public Optional<String> system() {
        return Optional.of(KafkaModule.SYSTEM);
    }

    @Override
    public String name(TopicEntry entry) {
        return entry.name();
    }

    @Override
    public void check(TopicEntry entry, Mistakes mistakes) {
        entry.declared().forEach((key, value) -> {
            if (!KafkaTopicLifecycle.SETTINGS.contains(key)) {
                mistakes.add(
                        SETTINGS + key,
                        "A set does not change this setting. Use "
                                + String.join(", ", new TreeSet<>(KafkaTopicLifecycle.SETTINGS)) + ".");
            } else if (value != null && value.isBlank()) {
                mistakes.add(SETTINGS + key, "It is empty. Give it a value, or null to take away the topic's own.");
            }
        });
    }

    /** One topic while it is planned. */
    private static final class Work {
        final TopicEntry entry;
        final List<Change> changes = new ArrayList<>();
        final List<String> reasons = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final List<String> operations = new ArrayList<>();
        final List<AlterConfigOp> settings = new ArrayList<>();
        /** What was found, for the etag; null when the topic does not exist. */
        String observed;
        /** The permission the caller lacks to make the change. */
        String missing;

        Integer partitions;
        boolean create;
        /** Said at once, whatever else is found. */
        Planned answer;

        Work(TopicEntry entry) {
            this.entry = entry;
        }

        void refused(String reason) {
            reasons.add(reason);
        }

        boolean open() {
            return answer == null && reasons.isEmpty() && !operations.isEmpty() && !unasked();
        }

        /**
         * A refusal can be about another topic, whose name is almost the same and which the caller may not read. So the
         * cluster is not asked, and every such topic gets the same answer.
         */
        private boolean unasked() {
            return create && missing != null;
        }

        Planned planned() {
            return answer != null ? answer : made().observing(observed).lacking(missing);
        }

        private Planned made() {
            if (!reasons.isEmpty()) {
                return Planned.blocked(changes, String.join(" ", reasons));
            }
            if (create) {
                Planned planned = Planned.create(changes, notes, operations.getFirst());
                return unasked() ? planned.unchecked(NOT_YOURS_TO_CHECK) : planned;
            }
            return operations.isEmpty() ? Planned.unchanged(notes) : Planned.change(changes, notes, operations);
        }
    }

    @Override
    public List<Planned> plan(SetPlace place, List<Declared<TopicEntry>> entries) {
        UUID clusterId = place.clusterId();
        List<Work> all = entries.stream().map(e -> new Work(e.entry())).toList();
        all.stream()
                .filter(work -> !may(clusterId, work, Permissions.DESTINATION_READ))
                .forEach(work -> work.answer = Planned.unreadable(UNREADABLE, needs(Permissions.DESTINATION_READ)));
        Answer<Topic> topics = batches.describe(clusterId, names(all));
        all.stream()
                .filter(work -> topics.hidden().contains(work.entry.name()))
                .forEach(work -> work.answer = Planned.unknown(HIDDEN));

        Answer<Map<String, Setting>> settings = batches.settings(
                clusterId,
                names(all.stream()
                        .filter(work -> topics.found().containsKey(work.entry.name()))
                        .filter(work -> !work.entry.declared().isEmpty())
                        .toList()));
        Rules limits = rules.of(clusterId);
        Optional<String> unmanaged = unavailable(clusterId, ClusterFeatureIds.KAFKA_CONFIG_MANAGE);
        for (Work work : all) {
            if (work.answer != null) {
                continue;
            }
            Topic topic = topics.found().get(work.entry.name());
            if (topic == null) {
                create(clusterId, work, limits);
            } else if (settings.hidden().contains(work.entry.name())) {
                work.answer = Planned.unknown(HIDDEN_SETTINGS);
            } else {
                change(work, topic, settings.found().getOrDefault(work.entry.name(), Map.of()), limits);
                if (!work.settings.isEmpty()) {
                    unmanaged.ifPresent(work::refused);
                }
                if (!work.changes.isEmpty() && !may(clusterId, work, ResourcePermissions.DESTINATION_UPDATE)) {
                    work.missing = needs(ResourcePermissions.DESTINATION_UPDATE);
                }
            }
        }
        validate(clusterId, all.stream().filter(Work::open).toList());
        return all.stream().map(Work::planned).toList();
    }

    private static List<String> names(List<Work> all) {
        return all.stream()
                .filter(work -> work.answer == null)
                .map(work -> work.entry.name())
                .toList();
    }

    private boolean may(UUID clusterId, Work work, String permission) {
        return may(clusterId, work.entry.name(), permission);
    }

    private boolean may(UUID clusterId, String topic, String permission) {
        return access.mayAll(clusterId, List.of(new Requirement(ResourceRef.destination(topic), permission)));
    }

    private void create(UUID clusterId, Work work, Rules limits) {
        TopicEntry entry = work.entry;
        work.create = true;
        if (entry.partitions() != null) {
            work.changes.add(new Change(PARTITIONS, null, String.valueOf(entry.partitions())));
        }
        if (entry.replicationFactor() != null) {
            work.changes.add(new Change(REPLICATION, null, String.valueOf(entry.replicationFactor())));
        }
        CreateRequest request = entry.request();
        request.settings().forEach((key, value) -> work.changes.add(new Change(SETTINGS + key, null, value)));
        if (!may(clusterId, work, ResourcePermissions.DESTINATION_CREATE)) {
            work.missing = needs(ResourcePermissions.DESTINATION_CREATE);
        }
        if (entry.partitions() == null || entry.replicationFactor() == null) {
            work.notes.add("The cluster's defaults decide what is not declared.");
        }
        work.operations.add("destination.create");
        rules.violations(
                        limits,
                        new ResourceId(KafkaKinds.TOPIC, ResourcePath.of(entry.name())),
                        KafkaTopicLifecycle.attributes(request))
                .forEach(violation -> work.refused(violation.message()));
    }

    private static void change(Work work, Topic topic, Map<String, Setting> now, Rules limits) {
        TopicEntry entry = work.entry;
        List<String> blocking = new ArrayList<>();
        Integer partitions = entry.partitions();
        if (partitions != null && partitions != topic.partitions()) {
            work.changes.add(new Change(PARTITIONS, String.valueOf(topic.partitions()), String.valueOf(partitions)));
            if (partitions < topic.partitions()) {
                blocking.add("The topic has " + topic.partitions() + " partitions, and their number cannot be lowered."
                        + " Declare at least that many, or leave the field out.");
            } else {
                work.partitions = partitions;
                work.operations.add("destination.increase-partitions");
                work.notes.add(MORE_PARTITIONS);
                KafkaCreationLimits.partitions(String.valueOf(partitions), limits)
                        .map(Violation::message)
                        .ifPresent(blocking::add);
            }
        }
        Integer replicas = entry.replicationFactor();
        if (replicas != null && replicas != topic.replicationFactor()) {
            work.changes.add(
                    new Change(REPLICATION, String.valueOf(topic.replicationFactor()), String.valueOf(replicas)));
            blocking.add("A set does not change the replication factor. Reassign the topic's partitions first, or leave"
                    + " the field out.");
        }
        settings(work, now);
        work.observed = topic + " "
                + entry.declared().keySet().stream()
                        .map(key -> key + "="
                                + (now.get(key) == null
                                        ? null
                                        : now.get(key).value() + " "
                                                + now.get(key).source()))
                        .toList();
        if (!work.settings.isEmpty()) {
            work.operations.add("destination.update-config");
            retention(entry, now, limits).ifPresent(blocking::add);
        }
        if (work.changes.isEmpty()) {
            return;
        }
        if (topic.internal()) {
            work.refused("The cluster manages its internal topics, so a set does not change them. Remove the entry.");
            return;
        }
        blocking.forEach(work::refused);
    }

    /** The declared settings that differ from what is in force, whoever set that. */
    private static void settings(Work work, Map<String, Setting> now) {
        List<String> inherited = new ArrayList<>();
        work.entry.declared().forEach((key, value) -> {
            Setting setting = now.get(key);
            String before = setting == null ? null : setting.value();
            if (value == null) {
                if (setting != null && setting.source() == ConfigSource.TOPIC) {
                    work.changes.add(new Change(SETTINGS + key, before, setting.defaultValue()));
                    work.settings.add(new AlterConfigOp(new ConfigEntry(key, null), AlterConfigOp.OpType.DELETE));
                }
            } else if (!same(value, before)) {
                work.changes.add(new Change(SETTINGS + key, before, value));
                work.settings.add(new AlterConfigOp(new ConfigEntry(key, value), AlterConfigOp.OpType.SET));
            } else if (setting.source() != ConfigSource.TOPIC) {
                inherited.add(key);
            }
        });
        if (!inherited.isEmpty()) {
            work.notes.add(inherited(inherited));
        }
    }

    static String inherited(List<String> keys) {
        return "The declared value of " + String.join(", ", keys) + " is also the cluster's default, and the topic has"
                + " none of its own. If the default changes, the topic changes with it.";
    }

    /** A list such as a cleanup policy has no order. */
    static boolean same(String declared, String now) {
        return now != null && parts(declared).equals(parts(now));
    }

    private static List<String> parts(String value) {
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .sorted()
                .toList();
    }

    /** As a change of the settings themselves: only one of the retention or the cleanup policy is asked. */
    private static Optional<String> retention(TopicEntry entry, Map<String, Setting> now, Rules limits) {
        List<String> keys = List.of(KafkaCreationLimits.CLEANUP_POLICY, KafkaCreationLimits.RETENTION_MS);
        Map<String, String> after = new HashMap<>();
        boolean touched = false;
        for (String key : keys) {
            Setting setting = now.get(key);
            String before = setting == null ? null : setting.value();
            String value = before;
            if (entry.declared().containsKey(key)) {
                String declared = entry.declared().get(key);
                value = declared != null || setting == null ? declared : setting.defaultValue();
            }
            touched |= value == null ? before != null : !same(value, before);
            after.put(key, value);
        }
        return touched
                ? KafkaCreationLimits.retention(
                        after.get(KafkaCreationLimits.CLEANUP_POLICY),
                        after.get(KafkaCreationLimits.RETENTION_MS),
                        limits)
                : Optional.empty();
    }

    private static String needs(String permission) {
        return "You need " + permission + " on this topic.";
    }

    private Optional<String> unavailable(UUID clusterId, String feature) {
        try {
            features.require(clusterId, feature);
            return Optional.empty();
        } catch (ConflictException e) {
            return Optional.of(e.getMessage());
        }
    }

    /** What the cluster itself says about the changes that nothing else stands in the way of. */
    private void validate(UUID clusterId, List<Work> open) {
        List<NewTopic> creations = open.stream()
                .filter(work -> work.create)
                .map(work -> new NewTopic(
                                work.entry.name(),
                                Optional.ofNullable(work.entry.partitions()),
                                Optional.ofNullable(work.entry.replicationFactor())
                                        .map(Integer::shortValue))
                        .configs(work.entry.request().settings()))
                .toList();
        Map<String, Integer> partitions = new HashMap<>();
        Map<String, Collection<AlterConfigOp>> settings = new HashMap<>();
        for (Work work : open) {
            if (work.partitions != null) {
                partitions.put(work.entry.name(), work.partitions);
            }
            if (!work.settings.isEmpty()) {
                settings.put(work.entry.name(), work.settings);
            }
        }
        List<Map<String, Refusal>> refusals = List.of(
                batches.refusedCreations(clusterId, creations),
                batches.refusedPartitions(clusterId, partitions),
                batches.refusedSettings(clusterId, settings));
        for (Work work : open) {
            refusals.stream()
                    .map(refused -> refused.get(work.entry.name()))
                    .filter(Objects::nonNull)
                    .forEach(refusal -> work.refused(refusal.to(
                            work.missing == null, topic -> may(clusterId, topic, Permissions.DESTINATION_READ))));
        }
    }
}
