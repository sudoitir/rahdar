package io.github.sudoitir.rahdar.system.kafka;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types only Kafka clusters raise (ADR-0260). */
public final class KafkaProblems {

    public static final ProblemType ACLS_UNAVAILABLE = ProblemType.define(
            "acls-unavailable",
            "Conflict",
            "The cluster has no authorizer configured, so access control lists cannot be read or changed. Configure an authorizer on the brokers to use them.",
            CONFLICT);

    public static final ProblemType KAFKA_ACL_REFUSED = ProblemType.define(
            "kafka-acl-refused",
            "Kafka refused this account",
            "The account signed in, but no Kafka ACL lets it read access control lists: that needs the Describe operation on the Cluster resource. Grant it that ACL, or use an account that has it.",
            FORBIDDEN);

    public static final ProblemType KAFKA_ACL_PARTIAL = ProblemType.define(
            "kafka-acl-partial",
            "Only part of the ACL change was applied",
            "Kafka changes access control lists one at a time, and one of them failed or was not confirmed. The ones before it are applied and stay applied; the rest were not attempted. The detail names each one that is missing. Preview the change again to see what is left, then run it again.",
            BAD_GATEWAY);

    public static final ProblemType TRANSACTION_NOT_HANGING = ProblemType.define(
            "transaction-not-hanging",
            "Conflict",
            "The transaction is not hanging, so it cannot be aborted. Only a transaction that has stopped making progress can be.",
            CONFLICT);

    public static final ProblemType TRANSACTION_MAY_BE_RUNNING = ProblemType.define(
            "transaction-may-be-running",
            "The transaction may still be running",
            "It is not certain that the cluster listed every running transaction, so this one may still be running, and aborting it would lose its records. Nothing was aborted. The detail says why, such as an account that may not describe every transactional id, and what to do.",
            CONFLICT);

    public static final ProblemType INVALID_CONFIG = ProblemType.define(
            "invalid-config",
            "Conflict",
            "The broker or a creation rule refused a setting, so nothing was applied. The preview shows which one and why.",
            CONFLICT);

    public static final ProblemType READ_ONLY = ProblemType.define(
            "read-only",
            "Conflict",
            "The cluster does not manage the offsets of this kind of group, so they cannot be changed here. The detail gives the reason.",
            CONFLICT);

    public static final ProblemType KAFKA_STALE = ProblemType.define(
            "kafka-stale",
            "Conflict",
            "The Kafka state a preview was built from has moved on (offsets, assignments or topic configuration), so nothing was changed. Preview again and confirm the new numbers.",
            CONFLICT);

    public static final ProblemType SCHEMA_DELETE_IN_DOUBT = ProblemType.define(
            "schema-delete-in-doubt",
            "Conflict",
            "The subject was soft-deleted, and the permanent delete did not finish, so its state is in doubt. Read the subject again to see what is left.",
            CONFLICT);

    public static final ProblemType SCHEMA_UNAVAILABLE = ProblemType.define(
            "schema-unavailable",
            "The schema registry is unavailable",
            "The cluster has no schema registry that Rahdar can reach, or it does not support this. The system property names the system; check the registry's address and credentials.",
            CONFLICT);

    public static final ProblemType INVALID_QUOTA = ProblemType.define(
            "invalid-quota",
            "The quota change is not valid",
            "The broker refused the client-quota change, so nothing was applied. The detail names the limit and why.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType QUOTAS_UNAVAILABLE = ProblemType.define(
            "quotas-unavailable",
            "Client quotas are unavailable",
            "The cluster does not serve the client-quota APIs, or the account may not use them. The detail gives the reason.",
            CONFLICT);

    public static final ProblemType CONNECT_UNREACHABLE = ProblemType.define(
            "connect-unreachable",
            "Kafka Connect is unreachable",
            "The Kafka Connect endpoint registered for the cluster did not answer in time. Check that it is running, and the endpoint and its credential in the cluster's connection settings.",
            SERVICE_UNAVAILABLE);

    public static final ProblemType CONNECTOR_NOT_FOUND = ProblemType.define(
            "connector-not-found",
            "The connector does not exist",
            "Kafka Connect has no connector of that name. It may have been deleted since the page was read.",
            NOT_FOUND);

    public static final ProblemType CONNECTOR_EXISTS = ProblemType.define(
            "connector-exists",
            "The connector already exists",
            "Kafka Connect already has a connector of that name, so it was not created. Change the existing one instead.",
            CONFLICT);

    public static final ProblemType CONNECT_REBALANCING = ProblemType.define(
            "connect-rebalancing",
            "Kafka Connect is rebalancing",
            "The Connect cluster is rebalancing, so it refused the request. Nothing was changed; retry in a moment.",
            CONFLICT);

    public static final ProblemType INVALID_CONNECTOR_CONFIG = ProblemType.define(
            "invalid-connector-config",
            "The connector settings are not valid",
            "The connector plugin refused the settings, so nothing was applied. The detail names the setting and why.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType CONNECTOR_IN_DOUBT = ProblemType.define(
            "connector-in-doubt",
            "The connector change is in doubt",
            "The request to Kafka Connect timed out or failed after it was sent, so the change may or may not have happened. Read the connector again to see what is there before repeating it.",
            BAD_GATEWAY);

    private KafkaProblems() {}
}
