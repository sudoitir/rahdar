package io.github.sudoitir.rahdar.feature.flow.web;

import io.github.sudoitir.rahdar.feature.flow.ApplicationSearch;
import io.github.sudoitir.rahdar.feature.flow.ApplicationSearch.ApplicationMatches;
import io.github.sudoitir.rahdar.feature.flow.DependencyService;
import io.github.sudoitir.rahdar.feature.flow.DependencyService.Direction;
import io.github.sudoitir.rahdar.feature.flow.DependencyService.NamedBy;
import io.github.sudoitir.rahdar.feature.flow.DependencyService.StartType;
import io.github.sudoitir.rahdar.feature.flow.DependencyView;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What stops when an application, a destination, a subscription or a cluster goes, across the estate. Read-only. */
@RestController
@RequestMapping("/dependencies")
@RequiredArgsConstructor
public class DependencyController {

    /** An answer may read the connections of many clusters. */
    private static final HeavyRequests.Endpoint READ =
            new HeavyRequests.Endpoint("dependency reads", 2, Duration.ofSeconds(30), 500);

    private static final HeavyRequests.Endpoint SEARCH =
            new HeavyRequests.Endpoint("application searches", 3, Duration.ofSeconds(10), ApplicationSearch.MAX_ITEMS);

    private final ApplicationSearch applications;
    private final DependencyService dependencies;
    private final HeavyRequests heavy;
    private final ActorResolver actors;

    /**
     * @param type what the question starts from; left out, it is the whole cluster
     * @param clusterId where the start is; not needed for an application with a client id of its own
     * @param namedBy what the application's name was taken from
     * @param direction {@code AFTER} for what stops without it, {@code BEFORE} for what it needs
     */
    @GetMapping
    public DependencyView dependencies(
            @RequestParam(required = false) StartType type,
            @RequestParam(required = false) UUID clusterId,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) NamedBy namedBy,
            @RequestParam(defaultValue = "AFTER") Direction direction) {
        return heavy.run(
                READ,
                actors.resolve().displayName(),
                run -> dependencies.view(type, clusterId, name, namedBy, direction, run));
    }

    /** The applications a question can start from, by a part of their name. */
    @GetMapping("/applications")
    public ApplicationMatches applications(@RequestParam String q) {
        return heavy.run(SEARCH, actors.resolve().displayName(), run -> applications.find(q, run));
    }
}
