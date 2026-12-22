package io.github.sudoitir.rahdar.kernel.core.internal;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Names every operation of the document after its controller and method, so a generated client reads
 * {@code UsersApi.usersList()} and a name changes only when the code does. Left to itself, springdoc numbers the
 * names that repeat ({@code list_7}) in the order it finds them, and one new endpoint renames the others.
 */
@Configuration
class OpenApiNames {

    private static final String SUFFIX = "Controller";
    private static final Pattern WORD = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");

    /** Names whose capitals the class name cannot carry. */
    private static final Map<String, String> SPELLED =
            Map.of("Rabbit Mq", "RabbitMQ", "Sql", "SQL", "Mcp", "MCP", "Mfa", "MFA");

    @Bean
    OperationCustomizer operationNames() {
        return (operation, handler) -> {
            String controller = handler.getBeanType().getSimpleName();
            operation.setOperationId(id(controller, handler.getMethod().getName()));
            operation.setTags(List.of(tag(controller)));
            return operation;
        };
    }

    /** {@code UsersController.list} is {@code usersList}; a method already named after its controller keeps its name. */
    static String id(String controller, String method) {
        String area = stem(controller);
        String first = area.substring(0, 1).toLowerCase(Locale.ROOT) + area.substring(1);
        if (method.startsWith(first)) {
            return method;
        }
        return first + method.substring(0, 1).toUpperCase(Locale.ROOT) + method.substring(1);
    }

    /** {@code KafkaSchemaController} is {@code Kafka schema}. */
    static String tag(String controller) {
        String words = WORD.matcher(stem(controller)).replaceAll(" ");
        for (Map.Entry<String, String> name : SPELLED.entrySet()) {
            if (words.equals(name.getKey()) || words.startsWith(name.getKey() + " ")) {
                return name.getValue() + words.substring(name.getKey().length()).toLowerCase(Locale.ROOT);
            }
        }
        return words.charAt(0) + words.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String stem(String controller) {
        return controller.endsWith(SUFFIX)
                ? controller.substring(0, controller.length() - SUFFIX.length())
                : controller;
    }
}
