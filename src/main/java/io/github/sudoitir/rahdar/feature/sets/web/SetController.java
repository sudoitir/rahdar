package io.github.sudoitir.rahdar.feature.sets.web;

import io.github.sudoitir.rahdar.feature.sets.SetPlanner;
import io.github.sudoitir.rahdar.feature.sets.web.SetViews.PlanSetRequest;
import io.github.sudoitir.rahdar.feature.sets.web.SetViews.SetPlanView;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Sets: files that declare what clusters should have. */
@RestController
@RequestMapping("/sets")
@RequiredArgsConstructor
public class SetController {

    /** A plan may read thousands of topics on many clusters. */
    private static final HeavyRequests.Endpoint PLANS =
            new HeavyRequests.Endpoint("set plans", 2, Duration.ofSeconds(90), 5_000);

    /** Shorter than the request, so that a cluster that hangs is reported and does not end the plan. */
    private static final Duration CLUSTERS = Duration.ofSeconds(75);

    private final SetPlanner planner;
    private final HeavyRequests heavy;
    private final ActorResolver actors;

    @Operation(
            summary = "Compare a set with its clusters",
            description =
                    "Says what applying the set would create or change now, field by field, and what stands in the"
                            + " way. Nothing is stored and nothing is changed. Entries the set leaves out are not mentioned, and"
                            + " fields an entry leaves out are left as they are. When the documents have mistakes the answer is a"
                            + " 422 problem of the type set-invalid, whose property problems lists all of them, each with its"
                            + " document, line, entry, field and message.")
    @PostMapping("/plan")
    public SetPlanView planSet(@Valid @RequestBody PlanSetRequest request) {
        return heavy.run(
                PLANS,
                actors.resolve().displayName(),
                _ -> SetPlanView.of(planner.plan(request.document(), request.values(), CLUSTERS)));
    }
}
