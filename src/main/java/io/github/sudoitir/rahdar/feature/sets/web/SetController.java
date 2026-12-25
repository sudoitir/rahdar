package io.github.sudoitir.rahdar.feature.sets.web;

import io.github.sudoitir.rahdar.feature.sets.SetPlanner;
import io.github.sudoitir.rahdar.feature.sets.web.SetViews.PlanSetRequest;
import io.github.sudoitir.rahdar.feature.sets.web.SetViews.SetPlanView;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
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

    private static final HeavyRequests.Endpoint PLANS =
            new HeavyRequests.Endpoint("set plans", 1, Duration.ofSeconds(50), 5_000);

    /** How many run at once for everybody. Together they leave half of the heavy requests to other pages. */
    private static final int AT_ONCE = 2;

    private static final String EVERYBODY = "set plans of everybody";

    /** Shorter than the request, so that a cluster that hangs is reported and does not end the plan. */
    private static final SetPlanner.Limits LIMITS =
            new SetPlanner.Limits(Duration.ofSeconds(40), Duration.ofSeconds(15));

    private final SetPlanner planner;
    private final HeavyRequests heavy;
    private final ActorResolver actors;

    @Operation(
            summary = "Compare a set with its clusters",
            description =
                    "Says what applying the set would create or change now, field by field, what stands in the way"
                            + " and whether you may do it. Nothing is stored and nothing is changed. Entries the set"
                            + " leaves out are not mentioned, and fields an entry leaves out are left as they are. When"
                            + " the documents have mistakes the answer is a 422 problem of the type set-invalid, whose property problems lists all of them, each with its"
                            + " document, line, entry, field and message.")
    @PostMapping("/plan")
    public SetPlanView planSet(@Valid @RequestBody PlanSetRequest request) {
        int cap = Math.min(AT_ONCE, Math.max(1, heavy.installationCap() / 2));
        // The user and not the token: several tokens of one user share the limit.
        return heavy.run(PLANS, actors.resolve().username(), _ -> {
            try (HeavyRequests.Permit _ = heavy.tryKeyed(EVERYBODY, cap, PLANS.time())
                    .orElseThrow(() -> HeavyLimitException.everybody(PLANS.name(), cap))) {
                return SetPlanView.of(planner.plan(request.document(), request.values(), LIMITS));
            }
        });
    }
}
