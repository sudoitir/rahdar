package io.github.sudoitir.rahdar.kernel.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OpenApiNamesTest {

    @ParameterizedTest
    @CsvSource({
        "UsersController, list, usersList",
        "KafkaController, kafkaTopics, kafkaTopics",
        "PluginAdminController, upload, pluginAdminUpload"
    })
    void anOperationIsNamedAfterItsControllerAndMethod(String controller, String method, String id) {
        assertThat(OpenApiNames.id(controller, method)).isEqualTo(id);
    }

    @ParameterizedTest
    @CsvSource({
        "KafkaSchemaController, Kafka schema",
        "RabbitMqController, RabbitMQ",
        "SqlStreamController, SQL stream",
        "McpToolsController, MCP tools",
        "TimeController, Time"
    })
    void aTagReadsAsWords(String controller, String tag) {
        assertThat(OpenApiNames.tag(controller)).isEqualTo(tag);
    }

    @Test
    void aNameWithoutTheSuffixIsKept() {
        assertThat(OpenApiNames.tag("Health")).isEqualTo("Health");
    }
}
