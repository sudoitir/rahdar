package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity.Key;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterRuleEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterRuleRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRule;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRuleMatch;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRulePreview;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The naming rules that list a Kafka topic as a dead-letter topic (ADR-0273): twelve built-in rules kept in code, a
 * cluster's switches on them, and the cluster's own rules. A rule is a pattern in a small grammar, never a regular
 * expression, so no rule can backtrack catastrophically. Matching runs in memory over the cached topic names. A match
 * is a statement of the name, never of the topic's purpose: the header check confirms it, and a re-drive that relies on
 * the name needs the operator's acknowledgement.
 */
@Service
@RequiredArgsConstructor
public class DeadLetterConventions {

    static final String RULE_SET = "DEAD_LETTER_RULE_SET";

    static final int MAX_CUSTOM_RULES = 50;

    private static final String BUILTIN = "builtin:";
    private static final String AUDIT_TARGET = "DEAD_LETTER_RULE";
    private static final String ORIGIN = "{origin}";
    private static final String GROUP = "{group}";
    private static final int MAX_PATTERN = 120;
    private static final int PREVIEW_LIMIT = 20;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{origin\\}|\\{group\\}");
    private static final Pattern LITERAL_CHARACTERS = Pattern.compile("[A-Za-z0-9._-]*");

    /** A built-in rule: its key, its pattern and the convention it comes from. */
    private record Builtin(String key, String pattern, String convention) {}

    private static final List<Builtin> BUILT_INS = List.of(
            new Builtin("origin.dlq", "{origin}.dlq", "Common"),
            new Builtin("origin-dlq", "{origin}-dlq", "Common"),
            new Builtin("origin_dlq", "{origin}_dlq", "Common"),
            new Builtin("dlq.origin", "dlq.{origin}", "Common"),
            new Builtin("dlq-origin", "dlq-{origin}", "Common"),
            new Builtin("origin.dlt", "{origin}.dlt", "Spring Kafka"),
            new Builtin("origin-dlt", "{origin}-dlt", "Spring Kafka"),
            new Builtin("origin_dlt", "{origin}_dlt", "Spring Kafka"),
            new Builtin("origin.deadletter", "{origin}.deadletter", "Common"),
            new Builtin("origin-dead-letter", "{origin}-dead-letter", "Common"),
            new Builtin("origin.dead-letter", "{origin}.dead-letter", "Common"),
            new Builtin("error.origin.group", "error.{origin}.{group}", "Spring Cloud Stream"));

    /**
     * A rule ready to match: {@code id} is {@code builtin:<key>} for a built-in and the row's id for a custom rule.
     * {@code originGroup} is the capture group that holds the {origin} text.
     */
    public record Rule(
            String id,
            String pattern,
            boolean builtin,
            boolean enabled,
            String convention,
            String createdBy,
            Instant createdAt,
            Pattern compiled,
            int originGroup) {

        Rule withEnabled(boolean on) {
            return new Rule(id, pattern, builtin, on, convention, createdBy, createdAt, compiled, originGroup);
        }
    }

    /**
     * A topic whose name a rule matched. {@code originName} is the {origin} text; {@code origin} is the canonical id of
     * the topic it names when that topic exists, else null.
     */
    public record Match(String kind, String name, Rule rule, String originName, String origin) {

        /** The matched topic's canonical id. */
        public String topic() {
            return new ResourceId(KindId.of(kind), ResourcePath.of(name)).format();
        }
    }

    /** What a re-drive needs of a name-derived origin: the topic the name gives and the pattern that gave it. */
    public record NameOrigin(String origin, String pattern) {}

    private final DeadLetterRuleRepository rules;
    private final DeadLetterMappingRepository mappings;
    private final DeadLetterExclusionRepository exclusions;
    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final AuditService audit;
    private final ClusterKinds kinds;
    private final SystemExtensions extensions;
    private final DestinationNames names;
    private final PermissionResolver permissions;
    private final DeadLetterCache deadLetters;
    private final OperationGate gate;
    private final AuditedChange changes;

    // ---- the grammar -------------------------------------------------------

    /** Refuses a pattern that breaks the grammar, with the message the web shows on the field. */
    static void validate(String pattern) {
        String text = pattern == null ? "" : pattern;
        if (text.length() > MAX_PATTERN) {
            throw invalid("Keep the pattern to 120 characters.");
        }
        String literals = text.replace(ORIGIN, "").replace(GROUP, "");
        if (!LITERAL_CHARACTERS.matcher(literals).matches()) {
            throw invalid("Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.");
        }
        if (count(text, ORIGIN) != 1) {
            throw invalid("Use {origin} once, where the original topic's name goes.");
        }
        if (count(text, GROUP) > 1) {
            throw invalid("Use {group} at most once.");
        }
        if (text.contains(ORIGIN + GROUP) || text.contains(GROUP + ORIGIN)) {
            throw invalid("Put at least one character between {origin} and {group}.");
        }
        if (literals.isEmpty()) {
            throw invalid("Add the characters that make it a dead-letter topic's name, such as .dlq.");
        }
    }

    private static DeadLetterMappingException invalid(String message) {
        return new DeadLetterMappingException(MessagesProblems.INVALID_DEAD_LETTER_RULE, "pattern", message);
    }

    private static int count(String text, String needle) {
        int found = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            found++;
        }
        return found;
    }

    /** Compiles a valid pattern: quoted literals, an unbounded {origin} and a {group} without dots, ignoring case. */
    private static Rule compile(
            String id,
            String pattern,
            boolean builtin,
            boolean enabled,
            String convention,
            String createdBy,
            Instant createdAt) {
        StringBuilder regex = new StringBuilder("^");
        Matcher placeholders = PLACEHOLDER.matcher(pattern);
        int groups = 0;
        int originGroup = 0;
        int last = 0;
        while (placeholders.find()) {
            if (placeholders.start() > last) {
                regex.append(Pattern.quote(pattern.substring(last, placeholders.start())));
            }
            groups++;
            if (ORIGIN.equals(placeholders.group())) {
                originGroup = groups;
                regex.append("(.+)");
            } else {
                regex.append("([^.]+)");
            }
            last = placeholders.end();
        }
        if (last < pattern.length()) {
            regex.append(Pattern.quote(pattern.substring(last)));
        }
        regex.append('$');
        return new Rule(
                id,
                pattern,
                builtin,
                enabled,
                convention,
                createdBy,
                createdAt,
                Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE),
                originGroup);
    }

    // ---- the rules of a cluster --------------------------------------------

    /**
     * The cluster's rules in matching order: the built-ins as switched, then its own by when they were added. One
     * repository read, so no transaction of its own: {@link #matches} calls it before it asks which kinds are logs.
     */
    public List<Rule> effective(UUID clusterId) {
        List<DeadLetterRuleEntity> rows = rules.findByClusterIdOrderByCreatedAtAsc(clusterId);
        Map<String, Boolean> switched = new HashMap<>();
        rows.stream()
                .filter(DeadLetterRuleEntity::builtin)
                .forEach(r -> switched.put(r.getBuiltinKey(), r.isEnabled()));
        List<Rule> out = new ArrayList<>();
        for (Builtin b : BUILT_INS) {
            out.add(compile(
                    BUILTIN + b.key(),
                    b.pattern(),
                    true,
                    switched.getOrDefault(b.key(), true),
                    b.convention(),
                    null,
                    null));
        }
        for (DeadLetterRuleEntity row : rows) {
            if (!row.builtin()) {
                out.add(compile(
                        row.getId().toString(),
                        row.getPattern(),
                        false,
                        row.isEnabled(),
                        null,
                        row.getCreatedBy(),
                        row.getCreatedAt()));
            }
        }
        return List.copyOf(out);
    }

    /** How many rules are switched on, built-ins and the cluster's own. */
    public static int enabled(List<Rule> all) {
        return (int) all.stream().filter(Rule::enabled).count();
    }

    // ---- matching ----------------------------------------------------------

    /**
     * The topics among the names that an enabled rule matches, by name. The first enabled rule that matches wins; a
     * name that starts with two underscores (Kafka's internal topics) and a kind that is not a log are skipped.
     */
    public List<Match> matches(UUID clusterId, Collection<Name> candidates) {
        return match(effective(clusterId), candidates, kind -> kinds.partitioned(clusterId, kind));
    }

    /** {@link #matches} over given rules and a test of which kinds are logs. */
    static List<Match> match(List<Rule> all, Collection<Name> candidates, Predicate<String> partitioned) {
        List<Rule> enabled = all.stream().filter(Rule::enabled).toList();
        if (enabled.isEmpty()) {
            return List.of();
        }
        Origins origins = new Origins(candidates);
        Map<String, Boolean> logs = new HashMap<>();
        List<Match> out = new ArrayList<>();
        for (Name candidate : candidates) {
            if (candidate.name().startsWith("__") || !logs.computeIfAbsent(candidate.kind(), partitioned::test)) {
                continue;
            }
            for (Rule rule : enabled) {
                Matcher m = rule.compiled().matcher(candidate.name());
                if (m.matches()) {
                    out.add(origins.match(candidate, rule, m.group(rule.originGroup())));
                    break;
                }
            }
        }
        out.sort(Comparator.comparing(Match::name).thenComparing(Match::kind));
        return out;
    }

    /** The names a cluster has, by kind, for finding an origin: the exact name first, then a single case-insensitive. */
    private static final class Origins {
        private final Map<String, Set<String>> exact = new HashMap<>();
        private final Map<String, Map<String, List<String>>> folded = new HashMap<>();

        Origins(Collection<Name> candidates) {
            for (Name n : candidates) {
                exact.computeIfAbsent(n.kind(), k -> new HashSet<>()).add(n.name());
                folded.computeIfAbsent(n.kind(), k -> new HashMap<>())
                        .computeIfAbsent(n.name().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                        .add(n.name());
            }
        }

        Match match(Name candidate, Rule rule, String originText) {
            String kind = candidate.kind();
            String resolved = null;
            if (exact.getOrDefault(kind, Set.of()).contains(originText)) {
                resolved = originText;
            } else {
                List<String> same = folded.getOrDefault(kind, Map.of())
                        .getOrDefault(originText.toLowerCase(Locale.ROOT), List.of());
                if (same.size() == 1) {
                    resolved = same.getFirst();
                }
            }
            String id = resolved == null ? null : new ResourceId(KindId.of(kind), ResourcePath.of(resolved)).format();
            return new Match(kind, candidate.name(), rule, originText, id);
        }
    }

    /**
     * The topic a re-drive may send a record of this dead-letter topic to when nothing else names one: read from the
     * topic's name by an enabled rule. Empty when the topic is mapped or excluded, no rule matches it, or the topic the
     * name gives does not exist.
     */
    @Transactional(readOnly = true)
    public Optional<NameOrigin> nameOrigin(UUID clusterId, String topicId) {
        ResourceId id;
        try {
            id = ResourceId.parse(topicId);
        } catch (RuntimeException _) {
            return Optional.empty();
        }
        if (mappings.findByClusterIdAndDeadLetter(clusterId, id.format()).isPresent()
                || exclusions.existsById(new Key(clusterId, id.format()))) {
            return Optional.empty();
        }
        return matches(clusterId, names.ofCluster(clusterId)).stream()
                .filter(m ->
                        m.name().equals(id.name()) && m.kind().equals(id.kind().value()))
                .filter(m -> m.origin() != null)
                .findFirst()
                .map(m -> new NameOrigin(m.origin(), m.rule().pattern()));
    }

    // ---- the API -----------------------------------------------------------

    /** The cluster's rules with how many topics the caller may read each matches, built-ins first. */
    @Transactional(readOnly = true)
    public List<DeadLetterRule> list(UUID clusterId) {
        access.requireVisible(clusterId);
        requireApplicable(clusterId);
        List<Rule> all = effective(clusterId);
        int[] counts = counts(clusterId, all);
        List<DeadLetterRule> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            out.add(view(all.get(i), counts == null ? null : counts[i]));
        }
        return out;
    }

    /** Per rule, the readable topics it would claim: those no earlier enabled rule matches. Null when never listed. */
    private int[] counts(UUID clusterId, List<Rule> all) {
        if (!names.status(clusterId).listed()) {
            return null;
        }
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.DESTINATION);
        Map<String, Boolean> logs = new HashMap<>();
        int[] counts = new int[all.size()];
        for (Name candidate : names.ofCluster(clusterId)) {
            if (candidate.name().startsWith("__")
                    || !logs.computeIfAbsent(candidate.kind(), k -> kinds.partitioned(clusterId, k))
                    || !readable.readable(candidate.name())) {
                continue;
            }
            boolean enabledEarlier = false;
            for (int i = 0; i < all.size(); i++) {
                Rule rule = all.get(i);
                if (rule.compiled().matcher(candidate.name()).matches()) {
                    if (!enabledEarlier) {
                        counts[i]++;
                    }
                    enabledEarlier |= rule.enabled();
                }
            }
        }
        return counts;
    }

    /** What happens to a naming rule. */
    enum RuleChange {
        ADD("add"),
        ENABLE("enable"),
        DISABLE("disable"),
        REMOVE("remove");

        /** What the audit row calls it. */
        private final String word;

        RuleChange(String word) {
            this.word = word;
        }
    }

    /**
     * What the gate holds of a change to one naming rule.
     *
     * @param ruleId null for a rule that is added
     */
    record DeadLetterRuleParams(UUID clusterId, RuleChange change, String ruleId, String pattern) {}

    /** Adds the cluster's own rule, switched on. */
    public DeadLetterRule add(UUID clusterId, String pattern) {
        return gated(planAdd(clusterId, pattern));
    }

    /** Switches a rule on or off; a rule already in that state is left as it is and nothing is audited. */
    public DeadLetterRule switchRule(UUID clusterId, String ruleId, boolean enabled) {
        requireManage(clusterId);
        Rule rule = find(clusterId, ruleId);
        return rule.enabled() == enabled ? view(rule, null) : gated(planSwitch(clusterId, ruleId, enabled));
    }

    /** Removes one of the cluster's own rules. A built-in can only be switched off. */
    public void remove(UUID clusterId, String ruleId) {
        gated(planRemove(clusterId, ruleId));
    }

    /** What {@link #add} would change, once the caller is known to manage the rules. */
    DeadLetterRuleParams planAdd(UUID clusterId, String pattern) {
        requireManage(clusterId);
        validate(pattern);
        requireRoomFor(clusterId, pattern);
        return new DeadLetterRuleParams(clusterId, RuleChange.ADD, null, pattern);
    }

    /** What {@link #switchRule} would change, once the caller is known to manage the rules. */
    DeadLetterRuleParams planSwitch(UUID clusterId, String ruleId, boolean enabled) {
        requireManage(clusterId);
        Rule rule = find(clusterId, ruleId);
        if (rule.enabled() == enabled) {
            throw new IllegalArgumentException("That rule is already " + (enabled ? "on." : "off."));
        }
        return new DeadLetterRuleParams(
                clusterId, enabled ? RuleChange.ENABLE : RuleChange.DISABLE, ruleId, rule.pattern());
    }

    /** What {@link #remove} would change, once the caller is known to manage the rules. */
    DeadLetterRuleParams planRemove(UUID clusterId, String ruleId) {
        requireManage(clusterId);
        Rule rule = find(clusterId, ruleId);
        if (rule.builtin()) {
            throw new ConflictException(
                    MessagesProblems.INVALID_DEAD_LETTER_RULE, "A built-in rule can be switched off, not removed.");
        }
        return new DeadLetterRuleParams(clusterId, RuleChange.REMOVE, ruleId, rule.pattern());
    }

    /** Whether the rule is on, off or not there now, for the gate, as the caller who must manage the rules. */
    String stateNow(DeadLetterRuleParams p) {
        requireManage(p.clusterId());
        return effective(p.clusterId()).stream()
                .filter(r -> p.change() == RuleChange.ADD
                        ? r.pattern().equalsIgnoreCase(p.pattern())
                        : r.id().equals(p.ruleId()))
                .findFirst()
                .map(r -> r.enabled() ? "on" : "off")
                .orElse("absent");
    }

    /** What the rule's pattern matches among the topics the caller may read, for the approver. */
    String matchesNow(DeadLetterRuleParams p) {
        if (!names.status(p.clusterId()).listed()) {
            return "The cluster's topics have not been listed yet, so what it matches is not known.";
        }
        return "Its pattern matches " + preview(p.clusterId(), p.pattern()).total() + " topics the requester may read.";
    }

    /** Runs an approved change as its requester. */
    void replay(DeadLetterRuleParams p) {
        requireManage(p.clusterId());
        gated(p);
    }

    @Gated("dead-letter-rule.change")
    private DeadLetterRule gated(DeadLetterRuleParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, String> params = new HashMap<>();
            params.put("change", p.change().word);
            params.put("pattern", p.pattern());
            if (p.ruleId() != null) {
                params.put("ruleId", p.ruleId());
            }
            AuditEvent event = begin(p.clusterId(), p.pattern(), params);
            String author = actors.resolve().displayName();
            return changes.run(event, () -> switch (p.change()) {
                case ADD -> insert(p, author);
                case ENABLE -> switched(p, true, author);
                case DISABLE -> switched(p, false, author);
                case REMOVE -> deleted(p);
            });
        });
    }

    private DeadLetterRule insert(DeadLetterRuleParams p, String author) {
        requireRoomFor(p.clusterId(), p.pattern());
        DeadLetterRuleEntity saved = rules.save(DeadLetterRuleEntity.custom(p.clusterId(), p.pattern(), author));
        return view(
                compile(
                        saved.getId().toString(),
                        p.pattern(),
                        false,
                        true,
                        null,
                        saved.getCreatedBy(),
                        saved.getCreatedAt()),
                null);
    }

    private DeadLetterRule switched(DeadLetterRuleParams p, boolean enabled, String author) {
        Rule rule = find(p.clusterId(), p.ruleId());
        DeadLetterRuleEntity row;
        if (rule.builtin()) {
            String key = p.ruleId().substring(BUILTIN.length());
            row = rules.findByClusterIdOrderByCreatedAtAsc(p.clusterId()).stream()
                    .filter(r -> key.equals(r.getBuiltinKey()))
                    .findFirst()
                    .orElseGet(() -> DeadLetterRuleEntity.override(p.clusterId(), key, enabled, author));
        } else {
            row = rules.findWithLockById(UUID.fromString(p.ruleId()))
                    .orElseThrow(() -> new NotFoundException("dead-letter rule", p.ruleId()));
        }
        row.enabled(enabled);
        rules.save(row);
        return view(rule.withEnabled(enabled), null);
    }

    private DeadLetterRule deleted(DeadLetterRuleParams p) {
        Rule rule = find(p.clusterId(), p.ruleId());
        rules.delete(rules.findWithLockById(UUID.fromString(p.ruleId()))
                .orElseThrow(() -> new NotFoundException("dead-letter rule", p.ruleId())));
        return view(rule, null);
    }

    /** Refuses a rule there already is, and one more than a cluster keeps. */
    private void requireRoomFor(UUID clusterId, String pattern) {
        List<DeadLetterRuleEntity> rows = rules.findByClusterIdOrderByCreatedAtAsc(clusterId);
        String folded = pattern.toLowerCase(Locale.ROOT);
        boolean taken = BUILT_INS.stream()
                        .anyMatch(b -> b.pattern().toLowerCase(Locale.ROOT).equals(folded))
                || rows.stream()
                        .anyMatch(r -> r.getPattern() != null
                                && r.getPattern().toLowerCase(Locale.ROOT).equals(folded));
        if (taken) {
            throw new ConflictException(MessagesProblems.INVALID_DEAD_LETTER_RULE, "That rule already exists.");
        }
        if (rows.stream().filter(r -> !r.builtin()).count() >= MAX_CUSTOM_RULES) {
            throw new ConflictException(
                    MessagesProblems.INVALID_DEAD_LETTER_RULE,
                    "A cluster keeps at most 50 rules of its own. Remove one first.");
        }
    }

    private void requireManage(UUID clusterId) {
        access.requireClusterOrForbid(clusterId, MessagePermissions.DEAD_LETTER_MANAGE);
        requireApplicable(clusterId);
    }

    /** The topics a pattern would match on the cluster now, among those the caller may read. */
    @Transactional(readOnly = true)
    public DeadLetterRulePreview preview(UUID clusterId, String pattern) {
        access.requireVisible(clusterId);
        requireApplicable(clusterId);
        validate(pattern);
        Rule candidate = compile("preview", pattern, false, true, null, null, null);
        List<Name> all = names.ofCluster(clusterId);
        List<Match> mine = match(List.of(candidate), all, kind -> kinds.partitioned(clusterId, kind));
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.DESTINATION);
        List<Match> visible =
                mine.stream().filter(m -> readable.readable(m.name())).toList();
        Set<String> mapped = new HashSet<>();
        mappings.findByClusterIdOrderByDeadLetterAsc(clusterId).forEach(m -> mapped.add(m.getDeadLetter()));
        Set<String> excluded = new HashSet<>();
        exclusions.findByCluster(clusterId).forEach(e -> excluded.add(e.getTopic()));
        Set<String> declared = deadLetters.of(clusterId).destinations().keySet();
        Set<String> already = new HashSet<>();
        matches(clusterId, all).forEach(m -> already.add(m.topic()));
        List<DeadLetterRuleMatch> shown = visible.stream()
                .limit(PREVIEW_LIMIT)
                .map(m -> new DeadLetterRuleMatch(
                        m.topic(), m.name(), m.origin(), listedAs(m, mapped, excluded, declared, already)))
                .toList();
        return new DeadLetterRulePreview(shown, visible.size());
    }

    private static String listedAs(
            Match m, Set<String> mapped, Set<String> excluded, Set<String> declared, Set<String> already) {
        String topic = m.topic();
        if (mapped.contains(topic)) {
            return "operator";
        }
        if (excluded.contains(topic)) {
            return "excluded";
        }
        if (declared.contains(m.name())) {
            return "broker";
        }
        return already.contains(topic) ? "convention" : null;
    }

    private Rule find(UUID clusterId, String ruleId) {
        return effective(clusterId).stream()
                .filter(r -> r.id().equals(ruleId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("dead-letter rule", ruleId));
    }

    private AuditEvent begin(UUID clusterId, String target, Map<String, ?> params) {
        return audit.begin(actors.resolve(), RULE_SET, AUDIT_TARGET, target, clusterId, null, params, false);
    }

    void requireApplicable(UUID clusterId) {
        if (extensions.forCluster(clusterId, DeadLetterTopics.class).isEmpty()) {
            throw new ConflictException(
                    BrokerProblems.UNAVAILABLE_ON_SYSTEM,
                    "This cluster's system has no naming rules for dead-letter topics.");
        }
    }

    private static DeadLetterRule view(Rule r, Integer matches) {
        return new DeadLetterRule(
                r.id(), r.pattern(), r.builtin(), r.enabled(), r.convention(), matches, r.createdBy(), r.createdAt());
    }
}
