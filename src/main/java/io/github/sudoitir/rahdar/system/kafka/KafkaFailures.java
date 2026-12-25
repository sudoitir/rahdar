package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import java.util.function.Supplier;

/** The driver's refusals as the problems Rahdar answers, carrying the driver's own words (ADR-0216). */
final class KafkaFailures {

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
        return BrokerFailures.change(call, KafkaFailures::translate);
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
