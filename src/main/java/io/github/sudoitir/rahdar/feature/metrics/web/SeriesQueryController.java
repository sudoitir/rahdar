package io.github.sudoitir.rahdar.feature.metrics.web;

import io.github.sudoitir.rahdar.feature.metrics.SeriesQuery;
import io.github.sudoitir.rahdar.feature.metrics.SeriesQuery.Split;
import io.github.sudoitir.rahdar.feature.metrics.SeriesQueryService;
import io.github.sudoitir.rahdar.feature.metrics.web.MetricViews.SeriesQueryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** One metric across clusters and subscriptions, for the caller's own reach. */
@RestController
@RequestMapping("/metrics/query")
@RequiredArgsConstructor
public class SeriesQueryController {

    private final SeriesQueryService queries;

    @GetMapping
    @Operation(summary = "One metric over chosen clusters and subscriptions, split, ranked and compared")
    public SeriesQueryResponse query(
            @RequestParam String metric,
            @RequestParam(required = false) @Parameter(description = "Every cluster the caller sees when left out.")
                    List<UUID> cluster,
            @RequestParam(required = false)
                    @Parameter(
                            description =
                                    "A part of a subscription's name, a pattern when it holds a *, or one whole name in double quotes.")
                    String name,
            @RequestParam(defaultValue = "CLUSTER") Split splitBy,
            @RequestParam(defaultValue = "8") int top,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String step,
            @RequestParam(defaultValue = "false") @Parameter(description = "Adds the window before to every series.")
                    boolean compare) {
        Instant end = to != null ? to : Instant.now();
        Instant start = from != null ? from : end.minus(Duration.ofHours(1));
        return queries.query(new SeriesQuery(
                metric,
                cluster == null ? List.of() : cluster,
                name,
                splitBy,
                top,
                start,
                end,
                step == null ? null : MetricSteps.parse(step),
                compare));
    }
}
