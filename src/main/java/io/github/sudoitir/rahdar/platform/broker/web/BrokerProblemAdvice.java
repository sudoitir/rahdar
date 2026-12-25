package io.github.sudoitir.rahdar.platform.broker.web;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.core.UnknownOutcome;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.broker.InvalidResourceIdException;
import io.github.sudoitir.rahdar.platform.broker.ManagementRefusal;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory;
import io.github.sudoitir.rahdar.platform.broker.UnsupportedSystemException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Broker transport failures and the safety cap, as problem details. */
@RestControllerAdvice
@RequiredArgsConstructor
class BrokerProblemAdvice {

    private static final Pattern CLUSTER_PATH = Pattern.compile("/clusters/([0-9a-fA-F-]{36})(?:/|$)");

    private static final Map<String, String> SYSTEM_NAMES =
            Map.of("kafka", "Kafka", "rabbitmq", "RabbitMQ", "artemis", "Artemis");

    private final ObjectProvider<NodeDirectory> directory;

    @ExceptionHandler(BrokerConnectionException.class)
    ProblemDetail onBrokerConnection(BrokerConnectionException e, HttpServletRequest request) {
        String system = e.system() != null ? e.system() : systemOf(request);
        boolean inDoubt = e instanceof ChangeInDoubtException;
        if (inDoubt) {
            UnknownOutcome.mark(request);
        }
        ProblemType type = inDoubt ? BrokerProblems.OUTCOME_UNKNOWN : typeFor(e.kind());
        ProblemDetail problem = Problems.of(type, e.getMessage());
        problem.setProperty("brokerErrorKind", e.kind().name());
        if (system != null) {
            problem.setProperty("system", system);
        }
        if (e.account() != null) {
            problem.setProperty("account", e.account().name());
        }
        return problem;
    }

    /**
     * A management refusal that reached the controller rather than being folded
     * into a per-node outcome — an address delete blocked by bound queues, or an
     * argument the broker will not accept. 409 rather than 400: the request is
     * well-formed, the resource's current state is what refuses it.
     */
    @ExceptionHandler(ManagementRefusal.class)
    ProblemDetail onManagementRefusal(ManagementRefusal e) {
        HttpStatus status = e.kind() == ManagementRefusal.Kind.ARGUMENT ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        ProblemDetail problem = Problems.of(BrokerProblems.MANAGEMENT_REFUSED, status, e.getMessage());
        problem.setProperty("refusalKind", e.kind().name());
        return problem;
    }

    @ExceptionHandler(EndpointRefusedException.class)
    ProblemDetail onEndpointRefused(EndpointRefusedException e) {
        ProblemDetail problem = Problems.of(BrokerProblems.ENDPOINT_REFUSED, e.getMessage());
        problem.setProperty("field", e.field());
        problem.setProperty("rule", e.rule());
        return problem;
    }

    @ExceptionHandler(UnsupportedSystemException.class)
    ProblemDetail onUnsupportedSystem(UnsupportedSystemException e) {
        return Problems.of(BrokerProblems.UNSUPPORTED_SYSTEM, e.getMessage());
    }

    @ExceptionHandler(InvalidResourceIdException.class)
    ProblemDetail onInvalidResourceId(InvalidResourceIdException e) {
        return Problems.of(BrokerProblems.INVALID_RESOURCE_ID, e.getMessage());
    }

    @ExceptionHandler(BulkCapExceededException.class)
    ProblemDetail onBulkCap(BulkCapExceededException e) {
        ProblemDetail problem = Problems.of(BrokerProblems.BULK_CAP_EXCEEDED, e.getMessage());
        problem.setProperty("affectedCount", e.affectedCount());
        problem.setProperty("cap", e.cap());
        return problem;
    }

    private static ProblemType typeFor(Kind kind) {
        return switch (kind) {
            case UNREACHABLE -> BrokerProblems.BROKER_UNREACHABLE;
            case THROTTLED -> BrokerProblems.BROKER_THROTTLED;
            case CREDENTIALS_REJECTED -> BrokerProblems.BROKER_CREDENTIALS_REJECTED;
            case NOT_AUTHORIZED -> BrokerProblems.BROKER_NOT_AUTHORIZED;
            case NOT_ARTEMIS -> BrokerProblems.BROKER_NOT_ARTEMIS;
            case WRONG_PATH -> BrokerProblems.BROKER_WRONG_PATH;
            case TLS_FAILED -> BrokerProblems.BROKER_TLS_FAILED;
            case BAD_RESPONSE -> BrokerProblems.BROKER_BAD_RESPONSE;
            case UNSUPPORTED_VERSION -> BrokerProblems.BROKER_UNSUPPORTED_VERSION;
        };
    }

    /**
     * The system of the cluster the request is about, for a failure whose own words do not name it: a driver error
     * without native metadata would otherwise read as the generic, Artemis-worded failure on a Kafka or RabbitMQ
     * cluster. Null outside a cluster's path, or for a cluster that is not registered.
     */
    private String systemOf(HttpServletRequest request) {
        Matcher m = CLUSTER_PATH.matcher(request.getRequestURI());
        NodeDirectory nodes = directory.getIfAvailable();
        if (nodes == null || !m.find()) {
            return null;
        }
        try {
            String id = nodes.system(UUID.fromString(m.group(1)));
            return id == null ? null : SYSTEM_NAMES.getOrDefault(id, id);
        } catch (RuntimeException _) {
            return null;
        }
    }
}
