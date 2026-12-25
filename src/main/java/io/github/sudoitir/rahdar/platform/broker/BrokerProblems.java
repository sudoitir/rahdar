package io.github.sudoitir.rahdar.platform.broker;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of talking to a broker: connection failures, refusals the broker gives, and what a system or resource kind cannot do (ADR-0260). */
public final class BrokerProblems {

    public static final ProblemType ENDPOINT_REFUSED = ProblemType.define(
            "endpoint-refused",
            "Broker address refused by the endpoint policy",
            "Rahdar does not connect to this address: it is link-local or unspecified, in a denied range, its host is denied, it cannot be read, or its host does not resolve. The problem names the field and the rule (link-local, unspecified, denied-range, denied-host, unparseable or unresolvable). An administrator can change the ranges and host patterns in the installation settings.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BROKER_UNREACHABLE = ProblemType.define(
            "broker-unreachable",
            "Broker unreachable",
            "Rahdar could not open a connection to the broker. Check that the node is running, the address and port are right, and no firewall blocks them.",
            BAD_GATEWAY);

    public static final ProblemType OUTCOME_UNKNOWN = ProblemType.define(
            "outcome-unknown",
            "The broker did not confirm the change",
            "The change was sent and the broker did not confirm it: the answer timed out or the connection was lost. It may have happened, and Rahdar does not repeat it. Check the resource before trying again.",
            BAD_GATEWAY);

    public static final ProblemType BROKER_THROTTLED = ProblemType.define(
            "broker-throttled",
            "Rahdar is throttling calls to this broker",
            "Rahdar limits how fast it calls each node so it never overloads a broker, and this call exceeded that limit. Retry in a moment.",
            SERVICE_UNAVAILABLE);

    public static final ProblemType BROKER_CREDENTIALS_REJECTED = ProblemType.define(
            "broker-credentials-rejected",
            "Broker rejected the credentials",
            "The broker refused the username and password stored for this cluster. Update the cluster's credentials. The problem names the account that was rejected.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BROKER_NOT_AUTHORIZED = ProblemType.define(
            "broker-not-authorized",
            "Broker refused this account",
            "The broker accepted the credentials but the account may not do this. Grant it the broker role the operation needs, or use another account.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BROKER_NOT_ARTEMIS = ProblemType.define(
            "broker-not-artemis",
            "No Artemis broker at this agent",
            "The management agent answered, but there is no Artemis broker behind it. Check the address of the agent and the broker name.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BROKER_WRONG_PATH = ProblemType.define(
            "broker-wrong-path",
            "No management endpoint at this address",
            "Something answered at this address but it is not the broker's management endpoint. Check the URL and its path.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BROKER_TLS_FAILED = ProblemType.define(
            "broker-tls-failed",
            "TLS handshake failed",
            "The TLS handshake with the broker failed. Check the broker's certificate, the trust store and whether the address should use TLS.",
            BAD_GATEWAY);

    public static final ProblemType BROKER_BAD_RESPONSE = ProblemType.define(
            "broker-bad-response",
            "Broker sent a response Rahdar cannot use",
            "The broker answered with something Rahdar could not read or does not expect. Check that the endpoint is the right system and version.",
            BAD_GATEWAY);

    public static final ProblemType BROKER_UNSUPPORTED_VERSION = ProblemType.define(
            "broker-unsupported-version",
            "Broker version not supported",
            "The broker runs a release Rahdar does not support. Upgrade the broker to a supported version.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType MANAGEMENT_REFUSED = ProblemType.define(
            "management-refused",
            "The broker refused this operation",
            "The broker rejected the operation, for example an address that queues are still bound to, or an argument it will not accept. The refusalKind property says which; the detail names what to change.",
            BAD_REQUEST,
            CONFLICT);

    public static final ProblemType UNSUPPORTED_SYSTEM = ProblemType.define(
            "unsupported-system",
            "Unsupported system",
            "The system the request names is not one this installation supports. Use one of the installed systems.",
            BAD_REQUEST);

    public static final ProblemType INVALID_RESOURCE_ID = ProblemType.define(
            "invalid-resource-id",
            "Invalid resource id",
            "The resource id in the request is not in the form the system uses. Copy the id from a listing.",
            BAD_REQUEST);

    public static final ProblemType BULK_CAP_EXCEEDED = ProblemType.define(
            "bulk-cap-exceeded",
            "Safety cap exceeded",
            "The operation would affect more resources than the safety cap allows. The problem gives the count and the cap; narrow the selection.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType DESTINATION_FULL = ProblemType.define(
            "destination-full",
            "Conflict",
            "The destination refused the message because it is full or blocked. Free space, consume messages or raise the limit, then retry.",
            CONFLICT);

    public static final ProblemType NOT_ROUTED = ProblemType.define(
            "not-routed",
            "Conflict",
            "No queue received the message, so nothing was stored. Check the exchange has a binding that matches the routing key.",
            CONFLICT);

    public static final ProblemType UNSUPPORTED_BY_RELEASE = ProblemType.define(
            "unsupported-by-release",
            "Conflict",
            "The cluster's brokers are too old to answer this request. Upgrade the brokers to use it.",
            CONFLICT);

    public static final ProblemType UNSUPPORTED_ON_KIND = ProblemType.define(
            "unsupported-on-kind",
            "Conflict",
            "The resource's kind does not have this operation, for example purging a stream. Use an operation the kind offers.",
            CONFLICT);

    public static final ProblemType UNSUPPORTED_ON_SYSTEM = ProblemType.define(
            "unsupported-on-system",
            "Conflict",
            "The cluster's system does not offer this. The detail names the system; the feature is hidden or disabled where the cluster cannot do it.",
            CONFLICT);

    public static final ProblemType IMMUTABLE_FIELD = ProblemType.define(
            "immutable-field",
            "Conflict",
            "The setting or field cannot be changed once the resource exists, or can only be changed by a restart. The detail gives the broker's words.",
            CONFLICT);

    public static final ProblemType INVALID_ARGUMENT = ProblemType.define(
            "invalid-argument",
            "Conflict",
            "A policy on the cluster refused the request, or the system answered that an argument conflicts with its state. The detail gives the broker's words.",
            CONFLICT);

    public static final ProblemType ENDPOINT_NOT_FOUND = ProblemType.define(
            "endpoint-not-found",
            "Conflict",
            "The system answered with a redirect or has no endpoint for this call, so Rahdar could not complete it. Check the address registered for the cluster.",
            CONFLICT);

    public static final ProblemType UNSUPPORTED_VERSION = ProblemType.define(
            "unsupported-version",
            "Conflict",
            "The cluster's version is outside what Rahdar supports for this operation. See the cluster's supported versions and upgrade the system or use another feature.",
            CONFLICT);

    /** A precondition the broker reported with a reason that has no type of its own; the reason is in the detail. */
    public static final ProblemType PRECONDITION_REFUSED = ProblemType.define(
            "precondition-refused",
            "Conflict",
            "The broker refused the operation because the resource is not in a state that allows it. The detail gives the broker's own words; change the state, or preview again.",
            CONFLICT);

    public static final ProblemType DELIVERY_STALE = ProblemType.define(
            "delivery-stale",
            "Conflict",
            "The message was received before the connection was recovered, so it can no longer be settled. Receive it again.",
            CONFLICT);

    public static final ProblemType HAS_CONSUMERS = ProblemType.define(
            "has-consumers",
            "Conflict",
            "The broker will not do this while consumers are attached. Stop the consumers or disconnect them, then retry.",
            CONFLICT);

    public static final ProblemType HAS_CHILDREN = ProblemType.define(
            "has-children",
            "Conflict",
            "The resource still has resources that depend on it, such as bindings or queues. Remove those first.",
            CONFLICT);

    public static final ProblemType NOT_EMPTY = ProblemType.define(
            "not-empty",
            "Conflict",
            "The resource still holds messages or members, and the operation requires it to be empty. Drain it or choose an operation that allows it.",
            CONFLICT);

    public static final ProblemType NOT_SUPPORTED = ProblemType.define(
            "not-supported",
            "Conflict",
            "The broker does not support this operation on this resource. Choose another operation.",
            CONFLICT);

    public static final ProblemType UNEXPECTED_SYSTEM = ProblemType.define(
            "unexpected-system",
            "Conflict",
            "The address answered as a different system than the cluster is registered as. Check the cluster's address.",
            CONFLICT);

    public static final ProblemType UNREACHABLE = ProblemType.define(
            "unreachable",
            "Conflict",
            "The connection to the broker was closed during the operation. Retry once the broker is reachable.",
            CONFLICT);

    public static final ProblemType PURGE_UNCOUNTED = ProblemType.define(
            "purge-uncounted",
            "Conflict",
            "The driver could not count the records a purge would skip, so a purge is not offered. Retry, or use another way to clear the data.",
            CONFLICT);

    public static final ProblemType PURGE_NOTHING_TO_SKIP = ProblemType.define(
            "purge-nothing-to-skip",
            "Conflict",
            "The subscription is already at the end of the log, so a purge would skip nothing.",
            CONFLICT);

    public static final ProblemType PURGE_REFUSED = ProblemType.define(
            "purge-refused",
            "Conflict",
            "The purge was refused: the group has active members, or its state changed since the preview. Stop the members or preview again.",
            CONFLICT);

    public static final ProblemType PRODUCE_UNAVAILABLE = ProblemType.define(
            "produce-unavailable",
            "Conflict",
            "The cluster's system cannot produce a record from Rahdar. Use a producer of your own.",
            CONFLICT);

    public static final ProblemType UNAVAILABLE_ON_SYSTEM = ProblemType.define(
            "unavailable-on-system",
            "Conflict",
            "The cluster's system has no resources of this class to work with. The feature does not apply to this kind of cluster.",
            CONFLICT);

    public static final ProblemType UNAVAILABLE_ON_KIND = ProblemType.define(
            "unavailable-on-kind",
            "Conflict",
            "The resource's kind cannot be browsed or used this way. The detail gives the system's own reason.",
            CONFLICT);

    public static final ProblemType ACTION_UNAVAILABLE = ProblemType.define(
            "action-unavailable",
            "Conflict",
            "The cluster's system does not offer this action on a single message, for example a partitioned log is append-only. The detail gives the reason.",
            CONFLICT);

    private BrokerProblems() {}
}
