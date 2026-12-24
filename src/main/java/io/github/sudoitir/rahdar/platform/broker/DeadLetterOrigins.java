package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.messaging.Message;
import java.util.Map;
import java.util.Optional;

/**
 * Where a dead-lettered record came from, as the record itself says, for a system whose dead letters are records
 * on a log (ADR-0242). A record that does not say has no origin here: an operator's mapping may still give one.
 */
public interface DeadLetterOrigins extends SystemExtension {

    /**
     * The name of the topic the record was dead-lettered from, read from its headers (the last value of a repeated
     * header wins); empty when no header the system knows names one.
     */
    Optional<String> originTopic(Map<String, byte[]> headers);

    /**
     * Whether the system dead-lettered only a note about the record, its headers, and left the record's own key and
     * value out. Such a dead letter holds nothing to send back. An ordinary record without a value is not one.
     */
    boolean headersOnly(Message deadLetter);
}
