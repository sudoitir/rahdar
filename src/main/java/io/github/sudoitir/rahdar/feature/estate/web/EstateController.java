package io.github.sudoitir.rahdar.feature.estate.web;

import io.github.sudoitir.rahdar.feature.estate.EstateFindService;
import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService;
import io.github.sudoitir.rahdar.feature.estate.EstateRange;
import io.github.sudoitir.rahdar.feature.estate.EstateSeriesService;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateSeries;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FindResult;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The estate reads (ADR-0238). Needs only a signed-in caller: an empty estate is a valid answer, and what is
 * in it is filtered to what the caller may see inside the services.
 */
@RestController
@RequestMapping("/estate")
@RequiredArgsConstructor
public class EstateController {

    private final EstateOverviewService overview;
    private final EstateSeriesService series;
    private final EstateFindService find;

    /** Everything the Dashboard shows, in one bounded read of the scrape cache. */
    @GetMapping("/overview")
    public Overview overview() {
        return overview.overview();
    }

    /** The estate's throughput and backlog over a range, summed over the clusters the caller may read in full. */
    @GetMapping("/series")
    public EstateSeries series(@RequestParam(defaultValue = "1h") EstateRange range) {
        return series.series(range);
    }

    /** Destinations and subscriptions across the visible clusters whose name matches {@code q}. */
    @GetMapping("/find")
    public FindResult find(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<String> kinds,
            @RequestParam(required = false) Integer limit) {
        return find.find(q, kinds, limit);
    }
}
