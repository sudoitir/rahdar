package com.acme.notes;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Assistant tools, offered on Rahdar's MCP endpoint while the plugin runs. Its name starts with
 * the plugin's id in snake_case and is declared in plugin.json with its posture ({@code read} or
 * {@code write}), its scope and its permission. Rahdar checks that permission before the tool
 * runs, on the subscription named by {@code subscription} on the cluster named by {@code clusterId} because the
 * scope is {@code resource}, so the tool itself does not. A key that may not read the subscription is told it does not exist,
 * and the tool never runs. A {@code read} tool is annotated read-only.
 *
 * <p>{@code acme_notes_count} names several clusters: plugin.json declares its {@code clusterIds} argument under
 * {@code clusters} with {@code acme-notes:count}, and Rahdar checks that permission on every cluster in the array
 * before the tool runs. When one is denied, the tool never runs and the answer does not say which.
 */
@Component
public class NotesTools {

    private final NotesService notes;

    public NotesTools(NotesService notes) {
        this.notes = notes;
    }

    @McpTool(
            name = "acme_notes_list",
            description = "Lists the notes operators left on a subscription, newest first.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true))
    public List<NotesController.NoteView> list(
            @McpToolParam(required = true, description = "The cluster's id") String clusterId,
            @McpToolParam(required = true, description = "The subscription's name") String subscription) {
        return notes.list(UUID.fromString(clusterId), subscription).stream().map(NotesController.NoteView::of).toList();
    }

    @McpTool(
            name = "acme_notes_count",
            description = "Counts the notes operators left on each of several clusters.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true))
    public Map<String, Long> count(
            @McpToolParam(required = true, description = "The clusters' ids") List<String> clusterIds) {
        Map<UUID, Long> counts =
                notes.countOn(clusterIds.stream().map(UUID::fromString).toList());
        Map<String, Long> answer = new LinkedHashMap<>();
        clusterIds.forEach(id -> answer.put(id, counts.getOrDefault(UUID.fromString(id), 0L)));
        return answer;
    }
}
