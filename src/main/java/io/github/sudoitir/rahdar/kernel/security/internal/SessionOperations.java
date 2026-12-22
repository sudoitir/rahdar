package io.github.sudoitir.rahdar.kernel.security.internal;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Ending the sessions of a user as an administrator: recorded and never held (ADR-0283). Only a handle names a session
 * here, because its identifier is the credential.
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
class SessionOperations {

    /** The handle names the session, see {@link SessionService#handle}. */
    record EndSession(UUID userId, String handle) {}

    /** {@code exceptHandle} is the administrator's own session when they end their other ones, or {@code null}. */
    record EndAllSessions(UUID userId, String exceptHandle) {}

    record EndSessionInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the user.")
            UUID userId,

            @Schema(requiredMode = REQUIRED, description = "The handle of the session, as the user's sessions list it.")
            String handle) {}

    record EndAllSessionsInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the user.")
            UUID userId) {}

    private final AppUserRepository users;

    @Bean
    GatedOperation<EndSession> userSessionEndOperation(SessionService sessions) {
        return new AccessOperation<>("user.session.end", EndSession.class) {
            @Override
            public String summary(EndSession p) {
                return "End a session of " + username(p.userId());
            }

            @Override
            public List<DisplayRow> display(EndSession p) {
                return List.of(
                        DisplayRow.of("User", username(p.userId())), new DisplayRow("Session", p.handle(), "ended"));
            }

            @Override
            public Effect estimate(EndSession p) {
                sessions.requireOpen(p);
                return new Effect(1, "sessions", etag(p.userId(), p.handle()), "They sign in again to continue.");
            }

            @Override
            public void replay(EndSession p) {
                sessions.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<EndAllSessions> userSessionEndAllOperation(SessionService sessions) {
        return new AccessOperation<>("user.session.end-all", EndAllSessions.class) {
            @Override
            public String summary(EndAllSessions p) {
                return (p.exceptHandle() == null ? "End every session of " : "End every other session of ")
                        + username(p.userId());
            }

            @Override
            public List<DisplayRow> display(EndAllSessions p) {
                return List.of(
                        DisplayRow.of("User", username(p.userId())),
                        DisplayRow.of(
                                "Sessions",
                                p.exceptHandle() == null ? "all ended" : "all ended except the one in use"));
            }

            /** Pinned to the user, not to the sessions open now: someone who keeps signing in must not prevent it. */
            @Override
            public Effect estimate(EndAllSessions p) {
                return new Effect(
                        sessions.countOpen(p), "sessions", etag(p.userId()), "They sign in again to continue.");
            }

            @Override
            public void replay(EndAllSessions p) {
                sessions.replay(p);
            }
        };
    }

    @Bean
    PublishedOperation<EndSessionInput, EndSession> publishedUserSessionEnd(SessionService sessions) {
        return new PublishedDeclaration<>(
                EndSession.class,
                EndSessionInput.class,
                "Ends one session of a user. It is never held for approval.",
                i -> sessions.planEnd(i.userId(), i.handle()));
    }

    @Bean
    PublishedOperation<EndAllSessionsInput, EndAllSessions> publishedUserSessionEndAll(SessionService sessions) {
        return new PublishedDeclaration<>(
                EndAllSessions.class,
                EndAllSessionsInput.class,
                "Ends every session of a user, except the one that asks. It is never held for approval.",
                i -> sessions.planEndAll(i.userId()));
    }

    private String username(UUID userId) {
        return users.findById(userId)
                .map(AppUserEntity::getUsername)
                .orElseThrow(() -> new NotFoundException("user", userId));
    }
}
