package io.github.sudoitir.rahdar.system.kafka;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types only Kafka clusters raise (ADR-0260). */
public final class KafkaProblems {

    public static final ProblemType ACLS_UNAVAILABLE = ProblemType.define(
            "acls-unavailable",
            "Conflict",
            "The cluster has no authorizer configured, so access control lists cannot be read or changed. Configure an authorizer on the brokers to use them.",
            CONFLICT);

    public static final ProblemType TRANSACTION_NOT_HANGING = ProblemType.define(
            "transaction-not-hanging",
            "Conflict",
            "The transaction is not hanging, so it cannot be aborted. Only a transaction that has stopped making progress can be.",
            CONFLICT);

    public static final ProblemType INVALID_CONFIG = ProblemType.define(
            "invalid-config",
            "Conflict",
            "The broker refused a setting, so nothing was applied. The preview shows which one and why.",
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

    private KafkaProblems() {}
}
