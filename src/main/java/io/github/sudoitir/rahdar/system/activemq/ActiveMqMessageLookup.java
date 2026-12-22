package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.rahdar.platform.broker.MessageLookup;
import org.springframework.stereotype.Component;

/** ActiveMQ Classic places a message by its JMS message id, which a selector can name. */
@Component
class ActiveMqMessageLookup implements MessageLookup {

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public String selectorOf(String position) {
        return "JMSMessageID = '" + position.replace("'", "''") + "'";
    }
}
