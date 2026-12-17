package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.rahdar.platform.broker.ReservedNames;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** ActiveMQ Classic's advisory topics, {@code ActiveMQ.Advisory.…}, on which the broker announces what happens in it. */
@Component
class ActiveMqReservedNames implements ReservedNames {

    static final String PREFIX = "ActiveMQ.Advisory.";

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public Optional<String> reason(String name) {
        return name != null && name.startsWith(PREFIX)
                ? Optional.of("'" + name + "' starts with '" + PREFIX
                        + "', which ActiveMQ Classic keeps for its advisory topics.")
                : Optional.empty();
    }
}
