package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.schema.SchemaCatalog;
import io.github.sudoitir.openbroker.kafka.schema.Subject;
import io.github.sudoitir.openbroker.kafka.schema.Subjects;
import io.github.sudoitir.openbroker.messaging.Cursor;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The schema catalog of one Kafka cluster. A registry that is not configured, or that refuses an operation, is a
 * {@link SchemaUnavailableException}, not a 500. Unknown is not unavailable: a named registry that has not been
 * reached yet is asked.
 */
@Service
@RequiredArgsConstructor
public class KafkaSchemaRegistry {

    private final BrokerGateway gateway;
    private final KafkaConnectionRepository connections;
    private final ClusterAccessGuard access;

    /** The most subjects one page holds: what the driver reads from the registry at a time, each with its versions. */
    public static final int PAGE = 100;

    /**
     * A page of subjects, at most {@value #PAGE} of them. {@code q} filters what one read of the registry returned, so
     * a page can hold fewer than asked, or none, and still have a next one. The cursor is the registry's own and how
     * many matches of that read were already given.
     */
    public CursorPage<Subject> subjects(UUID clusterId, String cursor, String q, Integer size) {
        int pageSize = Math.min(PAGE, CursorPage.size(size == null ? PAGE : size));
        access.requireCluster(clusterId, KafkaModule.SCHEMA_READ);
        Position from = Position.decode(cursor);
        Subjects read = call(clusterId, catalog -> catalog.subjects(new Cursor(from.token())));
        List<Subject> matching = read.items().stream()
                .filter(subject -> q == null || q.isBlank() || subject.name().contains(q))
                .toList();
        int start = Math.min(from.given(), matching.size());
        int end = Math.min(matching.size(), start + pageSize);
        String next = end < matching.size()
                ? new Position(end, from.token()).encode()
                : read.next()
                        .map(token -> new Position(0, token.token()).encode())
                        .orElse(null);
        return CursorPage.of(matching.subList(start, end), pageSize, next);
    }

    /** Where a list of subjects resumes: in the read that starts at the registry's token, after those already given. */
    private record Position(int given, String token) {

        String encode() {
            return given + ":" + token;
        }

        static Position decode(String cursor) {
            if (cursor == null || cursor.isBlank()) {
                return new Position(0, "");
            }
            int colon = cursor.indexOf(':');
            try {
                return new Position(Math.max(0, Integer.parseInt(cursor, 0, colon, 10)), cursor.substring(colon + 1));
            } catch (NumberFormatException | IndexOutOfBoundsException _) {
                throw new IllegalArgumentException(
                        "cursor is not one this endpoint gave; use the next of a previous page.");
            }
        }
    }

    public Subject subject(UUID clusterId, String name) {
        access.requireCluster(clusterId, KafkaModule.SCHEMA_READ);
        return call(clusterId, catalog -> catalog.subject(name));
    }

    public SchemaCatalog open(UUID clusterId) {
        ClusterConnection connection = gateway.cluster(clusterId);
        return connection
                .unwrap(SchemaCatalog.class)
                .orElseThrow(() -> new SchemaUnavailableException(
                        connection.system().id(), "This system has no schema registry."));
    }

    /** The catalog, after refusing one whose capability is unavailable. */
    public SchemaCatalog catalog(UUID clusterId) {
        SchemaCatalog catalog = open(clusterId);
        Assessment assessment = catalog.capability();
        if (assessment.status() == Assessment.Status.UNAVAILABLE) {
            throw new SchemaUnavailableException(kind(clusterId), assessment.reason());
        }
        return catalog;
    }

    public <T> T call(UUID clusterId, Function<SchemaCatalog, T> call) {
        String system = kind(clusterId);
        try {
            return call.apply(catalog(clusterId));
        } catch (BrokerException e) {
            throw translate(system, e);
        }
    }

    public String kind(UUID clusterId) {
        return connections
                .findById(clusterId)
                .map(KafkaConnectionEntity::getRegistryKind)
                .orElseThrow(() -> new NotFoundException("cluster", clusterId));
    }

    static RuntimeException translate(String system, BrokerException e) {
        // The driver says ABORTED when the registry refused the second half of a permanent delete. Any other write in
        // doubt had no answer at all.
        if (e.dispatch() == Dispatch.IN_DOUBT && e.status() != Status.ABORTED) {
            return BrokerFailures.inDoubt(e);
        }
        if (e.dispatch() == Dispatch.IN_DOUBT) {
            return new ConflictException(
                    KafkaProblems.SCHEMA_DELETE_IN_DOUBT,
                    "The subject was soft-deleted, and the permanent delete did not finish. The state is in doubt.",
                    e);
        }
        if (e.status() == Status.UNAVAILABLE || e.status() == Status.UNIMPLEMENTED) {
            return new SchemaUnavailableException(system, e.getMessage());
        }
        return KafkaFailures.translate(e);
    }

    static <T> T call(String system, Supplier<T> call) {
        try {
            return call.get();
        } catch (BrokerException e) {
            throw translate(system, e);
        }
    }
}
