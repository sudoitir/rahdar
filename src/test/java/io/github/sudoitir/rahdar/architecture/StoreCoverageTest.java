package io.github.sudoitir.rahdar.architecture;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.lifecycle.RegisteredStore;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * No table grows unnoticed (ADR-0134): every table a changelog creates either belongs to a store
 * under the data lifecycle, is a partition of one, or is listed here as bounded by design, with why.
 * A new table that is none of these fails the build until it gets a store or a reason.
 */
class StoreCoverageTest extends PostgresIntegrationTest {

    private static final Pattern CREATE =
            Pattern.compile("^CREATE TABLE (\\w+)\\b(?! PARTITION OF)", Pattern.MULTILINE);

    /** Tables that do not grow with use, and why. */
    private static final Map<String, String> BOUNDED_BY_DESIGN = Map.ofEntries(
            Map.entry("app_user", "configuration: one row per user"),
            Map.entry(
                    "approval_notice_route",
                    "configuration: at most one row per notification channel, removed with its channel"),
            Map.entry(
                    "dead_letter_rule", "configuration: at most 50 custom rules and one row per built-in per cluster"),
            Map.entry("dead_letter_exclusion", "configuration: one row per topic an operator excluded"),
            Map.entry(
                    "dead_letter_probe",
                    "cache: one row per rule-matched topic, pruned to the topics still matched on every probe pass"),
            Map.entry(
                    "cluster_feature_ledger",
                    "current state: one row per cluster, rewritten in place by its owner's assessment and removed with its cluster"),
            Map.entry(
                    "cluster_feature_refusal",
                    "current state: at most one row per cluster and feature, deleted when the feature works or is checked again"),
            Map.entry(
                    "cluster_kind",
                    "configuration: the kinds of the cluster's system, a few rows per cluster, removed with its cluster"),
            Map.entry(
                    "dead_letter_destination",
                    "current state: the cluster's dead-letter and expiry addresses, rewritten each discovery tick and removed with its cluster"),
            Map.entry(
                    "dead_letter_mapping",
                    "configuration: an operator's statement per dead-letter topic, removed with its cluster"),
            Map.entry(
                    "destination_name",
                    "current state: the names of the cluster's destinations, rewritten each discovery tick and removed with its cluster"),
            Map.entry(
                    "subscription_use",
                    "current state: one row per subscription and node, removed with its cluster or 40 days after its last read"),
            Map.entry(
                    "unread_expiry",
                    "current state: one row per subscription of a log, rewritten when it is asked about and removed with it"),
            Map.entry("unread_expiry_read", "current state: one row per cluster, removed with it"),
            Map.entry(
                    "node_capacity_day",
                    "at most three rows per node and day, removed with the node or after 400 days"),
            Map.entry(
                    "log_end",
                    "current state: one row per topic of the cluster, rewritten each hour and removed with its cluster or a week after its topic"),
            Map.entry(
                    "discovery_status",
                    "current state: one row per cluster, rewritten in place and removed with its cluster"),
            Map.entry(
                    "activemq_connection",
                    "configuration: one row per ActiveMQ Classic cluster, its declared nodes a few rows, removed with its cluster"),
            Map.entry(
                    "activemq_health",
                    "current state: one row per ActiveMQ Classic cluster, rewritten in place and removed with the cluster"),
            Map.entry("declared_cluster", "configuration: one row per cluster the clusters file declares"),
            Map.entry("tls_certificate", "configuration: one row per certificate an operator uploaded"),
            Map.entry("kafka_connection", "configuration: one row per Kafka cluster, removed with its cluster"),
            Map.entry(
                    "kafka_health",
                    "current state: one row per Kafka cluster, rewritten in place and removed with the cluster"),
            Map.entry(
                    "kafka_reassignment",
                    "current state: one row per replica move in progress, removed when the move finishes"),
            Map.entry(
                    "kafka_schema_binding",
                    "configuration: one row per topic side, at most two per topic, removed with its cluster"),
            Map.entry("rabbitmq_connection", "configuration: one row per RabbitMQ cluster, removed with its cluster"),
            Map.entry(
                    "rabbitmq_health",
                    "current state: one row per RabbitMQ cluster, rewritten in place and removed with the cluster"),
            Map.entry("role", "configuration"),
            Map.entry("role_permission", "configuration"),
            Map.entry("user_role", "configuration"),
            Map.entry("user_preference", "configuration: capped at 500 keys a person, and removed with its user"),
            Map.entry("user_group", "configuration: replaced at every sign-in, removed with its user"),
            Map.entry("team", "configuration"),
            Map.entry("board", "configuration: capped at 100 a person, and removed with its owner"),
            Map.entry("saved_view", "configuration: capped at 200 a person, and removed with its owner"),
            Map.entry("team_pattern", "configuration: removed with its team or its cluster"),
            Map.entry("team_member", "configuration: removed with its team or its user"),
            Map.entry("team_share", "configuration: removed with either team or its cluster"),
            Map.entry("identity_group_mapping", "configuration"),
            Map.entry("identity_provider_default_role", "configuration"),
            Map.entry("plugin_secret", "configuration: one row per plugin secret"),
            Map.entry("secret_key_state", "a single row: the current key version"),
            Map.entry("secret_rotation", "one row per key rotation an operator starts"),
            Map.entry("plugin_artifact", "one row per installed plugin version, removed on uninstall"),
            Map.entry("plugin_install", "one row per installed plugin"),
            Map.entry("plugin_license", "configuration: at most one 64 KiB file per plugin, deleted when it is purged"),
            Map.entry("plugin_installer", "configuration"),
            Map.entry("plugin_trusted_key", "configuration: one row per trusted publisher key"),
            Map.entry("plugin_trust_policy", "configuration: a single row"),
            Map.entry("plugin_upload", "trimmed to a day on every upload"),
            Map.entry("rahdar_config_property", "configuration"),
            Map.entry("rahdar_setting", "configuration: one row per overridden setting"),
            Map.entry(
                    "approval_policy_version",
                    "configuration: one row per change of an approval policy, kept because requests name the version that held them"),
            Map.entry(
                    "approval_policy_staged",
                    "configuration: what a plugin handed over, moved to the policies or deleted when that is over"),
            Map.entry("approval_hand_over", "a single row while policies wait to take over from a plugin"),
            Map.entry(
                    "approval_hand_over_grant",
                    "configuration: at most two rows per role, deleted when the hand-over is over"),
            Map.entry("commit_counter", "a single row: what a transaction id is raised by to make a position"),
            Map.entry("commit_counter_break", "written once, by the upgrade: one row per earlier restore it found"),
            Map.entry("audit_chain", "a single row: how the audit chain stands"),
            Map.entry("audit_chain_incoming", "empty outside a hand-over: a plugin's chain while it is copied"),
            Map.entry("audit_hand_over", "at most one row per plugin that handed its audit records over"),
            Map.entry("audit_chain_verification", "the last 100 verifications of the audit chain"),
            Map.entry("audit_destination", "configuration: one row per security tool that receives the audit trail"),
            Map.entry("audit_feed_state", "a single row: when the trail is complete from"),
            Map.entry(
                    "audit_legal_hold",
                    "configuration: at most 200 active ones, and the released ones are kept to show what was held"),
            Map.entry("audit_legal_hold_release", "configuration: at most one row per legal hold"),
            Map.entry(
                    "audit_receiver",
                    "one row per audit receiver plugin, removed when it is uninstalled, and one per feature or audit destination that follows the trail"),
            Map.entry(
                    "audit_receiver_gap",
                    "deleted once audited and delivered, so it holds only the gaps not yet told, and goes with its receiver"),
            Map.entry("job_run", "one row per installation-wide job"),
            Map.entry("job_run_log", "the last 50 runs of each installation-wide job"),
            Map.entry("metric_packing", "a single row: until when the samples are packed"),
            Map.entry("shedlock", "one row per installation-wide job"),
            Map.entry("cluster_lease", "one row per cluster, removed with it"),
            Map.entry("broker_identity", "one row per broker of a registered cluster, removed with it"),
            Map.entry("lifecycle_purge", "one row per store"),
            Map.entry("governance_policy", "configuration"),
            Map.entry("governance_rule", "configuration"),
            Map.entry("broker_credential", "configuration: one row per cluster"),
            Map.entry("broker_node", "configuration: one row per broker node"),
            Map.entry("broker_node_endpoint", "configuration: a node's addresses, one per plane and protocol"),
            Map.entry("broker_tls", "configuration"),
            Map.entry("cluster", "configuration"),
            Map.entry("plugin_cluster", "configuration"),
            Map.entry("plugin_cluster_state", "current state: one row per cluster of a plugin's kind, removed with it"),
            Map.entry("plugin_cluster_lease", "one row per cluster of a plugin's kind, removed with it"),
            Map.entry("environment", "configuration"),
            Map.entry(
                    "subscription_quiet_mark",
                    "configuration: one row per subscription an operator marked, removed with its cluster"),
            Map.entry(
                    "resource_description",
                    "configuration: one row per resource someone described, removed with its cluster"),
            Map.entry("subscription_snapshot", "current state: stale rows are reaped on every scrape sweep"),
            Map.entry("api_token", "configuration"),
            Map.entry("api_token_grant", "configuration"),
            Map.entry("alert_rule", "configuration"),
            Map.entry("alert_rule_channel", "configuration"),
            Map.entry("alert_rule_seed", "one row per seeded plugin rule"),
            Map.entry("alert_state", "current state: one row per non-OK subject"),
            Map.entry("notification_channel", "configuration"),
            Map.entry("rr_expectation", "configuration"),
            Map.entry("message_capture_node", "current state: one row per capturing node"),
            Map.entry("message_index_subscription", "configuration"),
            Map.entry(
                    "sql_query_history",
                    "bounded in time: its own daily pass drops whole partitions older than rahdar.sql.history-retention, and it goes with its user"),
            Map.entry(
                    "sql_saved_query",
                    "configuration: capped at rahdar.sql.max-saved-per-user a person, and removed with its owner"),
            Map.entry("artemis_config_declaration", "configuration"),
            Map.entry("artemis_config_node_state", "current state: one row per node"),
            Map.entry("artemis_config_owned_item", "current state: what Rahdar created on the brokers"),
            Map.entry("flow_client_edge", "current state: trimmed on every flow sample"),
            Map.entry("flow_demand", "current state: trimmed on every flow sample"),
            Map.entry("flow_node_sample", "current state: trimmed on every flow sample"),
            Map.entry("flow_route", "current state: trimmed on every flow sample"),
            Map.entry("artemis_setup_finding_acceptance", "configuration: an operator's accepted risks"),
            Map.entry("plugin_message_registration", "configuration"),
            Map.entry("plugin_message_registration_node", "current state: one row per node and registration"),
            Map.entry(
                    "plugin_owner_work",
                    "configuration: one row per unit of plugin work, removed on withdraw or purge"),
            Map.entry("local_totp", "configuration: one row per user with an authenticator app"),
            Map.entry("local_totp_pending", "current state: one row per user mid-enrolment, replaced on a retry"),
            Map.entry("local_recovery_code", "configuration: ten rows per user, replaced when regenerated"),
            Map.entry("local_recovery_key", "a single row: the recovery codes' HMAC key"),
            Map.entry("user_entities", "configuration: one row per user with a passkey"),
            Map.entry("user_credentials", "configuration: one row per passkey"));

    @Autowired
    LifecycleRegistry registry;

    @Test
    void everyTableThatGrowsWithUseBelongsToAStore() throws IOException {
        Set<String> stored = registry.all().stream()
                .map(RegisteredStore::def)
                .flatMap(def -> def.tables().stream())
                .collect(Collectors.toSet());
        Set<String> uncovered = new TreeSet<>();
        for (String table : createdTables()) {
            if (!stored.contains(table) && !BOUNDED_BY_DESIGN.containsKey(table)) {
                uncovered.add(table);
            }
        }
        assertThat(uncovered)
                .as("tables with no store under the data lifecycle and no reason in BOUNDED_BY_DESIGN")
                .isEmpty();
    }

    @Test
    void theAllowlistNamesOnlyRealTablesThatNoStoreClaims() throws IOException {
        Set<String> stored =
                registry.all().stream().flatMap(s -> s.def().tables().stream()).collect(Collectors.toSet());
        assertThat(createdTables()).containsAll(BOUNDED_BY_DESIGN.keySet());
        assertThat(BOUNDED_BY_DESIGN.keySet()).doesNotContainAnyElementsOf(stored);
    }

    private static Set<String> createdTables() throws IOException {
        Set<String> tables = new TreeSet<>();
        for (Resource changeset :
                new PathMatchingResourcePatternResolver().getResources("classpath:db/changelog/*/*/changes/*.sql")) {
            CREATE.matcher(changeset.getContentAsString(UTF_8)).results().forEach(m -> tables.add(m.group(1)));
        }
        return tables;
    }
}
