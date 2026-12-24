package io.github.sudoitir.rahdar.feature.boards;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * One panel: what it asks for and how it is drawn. A newer release may add a field or a kind, and this one still reads
 * its boards during a rolling upgrade: it passes over the field, and a kind it does not know is {@link PanelKind#UNKNOWN}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Panel(
        @Schema(requiredMode = REQUIRED, description = "Unique on its board.")
        String id,

        @Schema(requiredMode = REQUIRED) PanelKind kind,

        @Schema(nullable = true, description = "Its title; one is made from what it asks for when left out.")
        String title,

        @Schema(requiredMode = REQUIRED, minimum = "1", maximum = "4", description = "Quarters of the board's width.")
        int width,

        @Schema(nullable = true, description = "The metric; null only for alerts.")
        String metric,

        @Schema(description = "The clusters it reads; empty for every cluster the reader sees.")
        List<UUID> clusters,

        @Schema(
                nullable = true,
                description =
                        "A part of a subscription's name, a pattern when it holds a *, or one whole name in double quotes.")
        String name,

        @Schema(nullable = true, description = "What gets a line or a row of its own.")
        PanelSplit splitBy,

        @Schema(nullable = true, minimum = "1", maximum = "20")
        Integer top,

        @Schema(description = "Whether the window before is drawn beside it; false when left out.")
        Boolean compare,

        @Schema(nullable = true, description = "The value it warns from.")
        Double warnAt,

        @Schema(nullable = true, description = "The value that is critical.")
        Double criticalAt) {

    public Panel {
        compare = Boolean.TRUE.equals(compare);
    }

    public enum PanelKind {
        /** Lines over time. */
        CHART,
        /** One figure, and how it changed. */
        FIGURE,
        /** The largest, in rows. */
        TOP,
        /** The alerts that fire. */
        ALERTS,
        /** Of a newer release. It cannot be drawn here, nor its board changed. */
        @JsonEnumDefaultValue
        UNKNOWN
    }

    public enum PanelSplit {
        TOTAL,
        CLUSTER,
        SUBSCRIPTION
    }
}
