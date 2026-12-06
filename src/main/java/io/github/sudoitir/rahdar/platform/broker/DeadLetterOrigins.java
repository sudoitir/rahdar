package io.github.sudoitir.rahdar.platform.broker;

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
}
