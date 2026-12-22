package io.github.sudoitir.rahdar.feature.alerting;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteService.RouteDeleteParams;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteService.RouteSetParams;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteRequest;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The changes of who is told about approval requests, for the gate and by their type. As with a channel, one is
 * destructive when somebody is no longer told, or told less.
 */
@Configuration(proxyBeanMethods = false)
class ApprovalRouteOperations {

    private static final String UNIT = "notification routes";

    @Bean
    GatedOperation<RouteSetParams> approvalNoticeRouteSetOperation(
            ApprovalRouteService routes, ApprovalRouteRules rules) {
        return new OperationDeclaration<>(
                ApprovalRouteService.SET,
                RouteSetParams.class,
                p -> traits(ApprovalRouteRules.silences(p.before(), p.after())),
                _ -> OperationScope.GLOBAL,
                p -> (p.before() == null ? "Tell " : "Change what is told to ") + "notification channel " + p.channel()
                        + " about approval requests",
                p -> rules.rows(p.channel(), p.before(), p.after()),
                p -> new Effect(
                        1,
                        UNIT,
                        routes.stateNow(p),
                        ApprovalRouteRules.silences(p.before(), p.after())
                                ? "Somebody who hears about a request today may no longer, or hear less."
                                : null),
                routes::replay);
    }

    @Bean
    GatedOperation<RouteDeleteParams> approvalNoticeRouteDeleteOperation(
            ApprovalRouteService routes, ApprovalRouteRules rules) {
        return new OperationDeclaration<>(
                ApprovalRouteService.DELETE,
                RouteDeleteParams.class,
                _ -> traits(true),
                _ -> OperationScope.GLOBAL,
                p -> "Stop telling notification channel " + p.channel() + " about approval requests",
                p -> rules.rows(p.channel(), p.before(), null),
                p -> new Effect(
                        1, UNIT, routes.stateNow(p), "The channel stays, and so do the alert rules that notify it."),
                routes::replay);
    }

    private static Set<Trait> traits(boolean silences) {
        return silences ? Set.of(Trait.SETTINGS, Trait.DESTRUCTIVE) : Set.of(Trait.SETTINGS);
    }

    // ---- by type -------------------------------------------------------------------------------

    record RouteSetInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the notification channel.")
            UUID channelId,

            @Schema(requiredMode = REQUIRED, description = "What its route says afterwards, in full.")
            ApprovalNoticeRouteRequest route) {}

    record RouteDeleteInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the notification channel.")
            UUID channelId) {}

    @Bean
    PublishedOperation<RouteSetInput, RouteSetParams> publishedApprovalNoticeRouteSet(
            ApprovalRouteService routes, Validator validator) {
        return new PublishedDeclaration<>(
                RouteSetParams.class,
                RouteSetInput.class,
                "Tells a notification channel about approval requests, or changes what it is told.",
                i -> routes.planSet(i.channelId(), InputRules.checked(validator, i.route())));
    }

    @Bean
    PublishedOperation<RouteDeleteInput, RouteDeleteParams> publishedApprovalNoticeRouteDelete(
            ApprovalRouteService routes) {
        return new PublishedDeclaration<>(
                RouteDeleteParams.class,
                RouteDeleteInput.class,
                "Stops telling a notification channel about approval requests. The channel stays.",
                i -> routes.planDelete(i.channelId()));
    }
}
