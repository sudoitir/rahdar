package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A Classic message is selected by its own id, whatever the id holds. */
class ActiveMqMessageLookupTest {

    private final ActiveMqMessageLookup lookup = new ActiveMqMessageLookup();

    @Test
    void selectsTheMessageOfThatIdOnClassic() {
        assertThat(lookup.system()).isEqualTo(ActiveMqModule.SYSTEM);
        assertThat(lookup.selectorOf("ID:app-1-1700000000000-1:1:1:1:7"))
                .isEqualTo("JMSMessageID = 'ID:app-1-1700000000000-1:1:1:1:7'");
    }

    @Test
    void anIdCannotEndTheTextItIsPutIn() {
        assertThat(lookup.selectorOf("x' OR '1' = '1")).isEqualTo("JMSMessageID = 'x'' OR ''1'' = ''1'");
    }
}
