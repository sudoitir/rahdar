package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.kafka.admin.KafkaErrors;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** The driver's refusals as the problems Rahdar answers, carrying the driver's own words (ADR-0216). */
final class KafkaFailures {

    /** Answers of the controller to an election that the driver reports like a lost connection: nothing was changed. */
    private static final Set<String> ELECTION_REFUSED = Set.of(
            "PreferredLeaderNotAvailableException",
            "EligibleLeadersNotAvailableException",
            "ElectionNotNeededException");

    private KafkaFailures() {}

    static <T> T call(Supplier<T> call) {
        try {
            return call.get();
        } catch (BrokerException e) {
            throw translate(e);
        }
    }

    /** The call that writes; one the cluster did not confirm is in doubt ({@link BrokerFailures#change}). */
    static <T> T change(Supplier<T> call) {
        return BrokerFailures.change(
                () -> {
                    try {
                        return call.get();
                    } catch (BrokerException e) {
                        throw refusedElection(e);
                    }
                },
                KafkaFailures::translate);
    }

    private static RuntimeException refusedElection(BrokerException e) {
        Map<String, String> metadata = e.info().metadata();
        if (!ELECTION_REFUSED.contains(metadata.getOrDefault(KafkaErrors.NATIVE_CODE, ""))) {
            return e;
        }
        return new ConflictException(
                BrokerProblems.PRECONDITION_REFUSED,
                "Kafka did not elect the leader: " + metadata.getOrDefault(KafkaErrors.NATIVE_ERROR, e.getMessage()),
                e);
    }

    static RuntimeException translate(BrokerException e) {
        return switch (e.status()) {
            case FAILED_PRECONDITION ->
                ErrorReasons.PRECONDITION_FAILED.equals(e.reason())
                        ? new KafkaStaleException(e.getMessage())
                        : BrokerFailures.preconditionFailed(e);
            case INVALID_ARGUMENT, OUT_OF_RANGE -> new IllegalArgumentException(e.getMessage(), e);
            case NOT_FOUND -> new NotFoundException(e.getMessage());
            default -> BrokerFailures.translate(e);
        };
    }
}
