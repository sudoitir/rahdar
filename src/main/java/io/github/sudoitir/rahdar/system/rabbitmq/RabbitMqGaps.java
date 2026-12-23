package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Why a RabbitMQ list may be short, for a list that can be narrowed to one virtual host (ADR-0304). */
@Component
@RequiredArgsConstructor
class RabbitMqGaps {

    private final ListGaps gaps;

    /**
     * The gaps of a list that was read, by its kind, with what the read itself {@code seen}. One of a single virtual host
     * has a row only where the account may enter it; where it has none, RabbitMQ may have left them out, as it does for
     * federation links.
     */
    List<ListGap> of(UUID clusterId, String kind, String vhost, boolean empty, List<ListGap> seen) {
        if (blank(vhost)) {
            return gaps.of(clusterId, kind, seen);
        }
        return gaps.of(
                clusterId,
                "",
                empty ? Stream.concat(seen.stream(), hidden(clusterId, vhost)).toList() : seen);
    }

    /**
     * Why nothing can be listed of the one virtual host that was asked for: the account may not enter it. RabbitMQ
     * answers not found in 4.4 and not authorised in 3.13. Empty when the read failed for another reason.
     */
    List<ListGap> behind(UUID clusterId, String vhost, RuntimeException failure) {
        return blank(vhost) || !refused(failure)
                ? List.of()
                : gaps.of(clusterId, "", hidden(clusterId, vhost).toList());
    }

    /** The gap of the one virtual host, which the stored one may count among others and not name. */
    private Stream<ListGap> hidden(UUID clusterId, String vhost) {
        return gaps.any(clusterId, RabbitMqListVisibility.contentsOf(vhost))
                ? Stream.of(RabbitMqListVisibility.hidden(List.of(vhost)))
                : Stream.empty();
    }

    /** The gap of a list that was cut at the most that is read of one. */
    static List<ListGap> cut(boolean truncated, String rows) {
        return truncated
                ? List.of(ListGap.missing(
                        "Only the first %,d %s were read. The rest are missing.".formatted(RabbitMqReads.CAP, rows)))
                : List.of();
    }

    /** Whether RabbitMQ refused what is in a virtual host, as it does for one that is not there too. */
    static boolean refused(RuntimeException failure) {
        return switch (failure) {
            case BrokerException e -> e.status() == Status.NOT_FOUND || e.status() == Status.PERMISSION_DENIED;
            case BrokerConnectionException e -> e.kind() == BrokerConnectionException.Kind.NOT_AUTHORIZED;
            case NotFoundException _ -> true;
            default -> false;
        };
    }

    private static boolean blank(String vhost) {
        return vhost == null || vhost.isBlank();
    }
}
