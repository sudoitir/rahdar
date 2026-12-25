package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.feature.messages.MessageService.Outcome;
import io.github.sudoitir.rahdar.platform.mcp.McpReportable;

/**
 * A replayed action on messages that did not reach them all. Its caller learns nothing but whether it returned, so a
 * partial outcome is raised: an approved request must not read as done.
 */
public class MessagesPartlyDoneException extends RuntimeException implements McpReportable {

    MessagesPartlyDoneException(Outcome.Partial partial) {
        super(partial.summary());
    }

    @Override
    public String mcpMessage() {
        return getMessage();
    }
}
