package io.github.sudoitir.rahdar.kernel.approval.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** A hand-over while alerting is switched off: the routes are named as left out, and nothing else is in the way. */
class HandedOverRoutesTest {

    private static final NoticeRoute ROUTE =
            new NoticeRoute(UUID.randomUUID(), List.of(HeldEvent.Kind.REQUESTED), true, null, null);

    private final HandedOverRoutes routes =
            new HandedOverRoutes(new StaticListableBeanFactory().getBeanProvider(ApprovalNoticeRoutes.class));

    @Test
    void eachRouteIsLeftOutAndSaysWhy() {
        assertThat(routes.take("acme-approvals", List.of(ROUTE), "ops"))
                .singleElement()
                .satisfies(result -> {
                    assertThat(result.outcome()).isEqualTo(RouteOutcome.LEFT_OUT);
                    assertThat(result.reason()).contains("switched off");
                });
        assertThat(HandedOverRoutes.change(routes.plan("acme-approvals", List.of(ROUTE))))
                .isFalse();
    }

    @Test
    void theSwitchGoesOnWithoutIt() {
        assertThat(routes.startingWithout("acme-approvals")).isEmpty();
        assertThatCode(() -> {
                    routes.settled("acme-approvals");
                    routes.withdraw("acme-approvals");
                    routes.requireMayChange();
                })
                .doesNotThrowAnyException();
    }

    @Test
    void anExportSaysNothingAboutRoutesInsteadOfThatThereAreNone() {
        assertThat(routes.seen()).isNull();
    }
}
