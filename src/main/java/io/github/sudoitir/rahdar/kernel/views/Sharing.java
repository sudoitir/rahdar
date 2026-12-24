package io.github.sudoitir.rahdar.kernel.views;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.AccessLoader;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The rules of what a user keeps and may share: it belongs to its owner, who alone changes it, and is private, a team's
 * or everyone's. Who is in a team is asked at every read, so leaving it ends the access.
 */
@Component
@RequiredArgsConstructor
public class Sharing {

    private static final int MAX_NAME = 80;

    private final ActorResolver actors;
    private final AccessLoader access;
    private final AuditService audit;

    /** The signed-in user. A key does what its grants say, and none of them is what its owner keeps. */
    public UUID caller(String things) {
        Actor actor = actors.resolve();
        if (actor.userId() == null || actor.tokenName() != null) {
            throw new SessionRequiredException("Sign in to use " + things + ".");
        }
        return actor.userId();
    }

    public UUID[] teamsOf(UUID user) {
        return access.of(user).teamPermissions().keySet().toArray(UUID[]::new);
    }

    /** Who a row with these columns is for. */
    public static Audience audienceOf(boolean everyone, UUID teamId) {
        if (everyone) {
            return Audience.EVERYONE;
        }
        return teamId == null ? Audience.PRIVATE : Audience.TEAM;
    }

    /** The name without the space around it; {@code thing} is what a refusal calls it. */
    public static String checkedName(String thing, String name) {
        String stripped = name == null ? "" : name.strip();
        if (stripped.isEmpty() || stripped.length() > MAX_NAME || stripped.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("A " + thing + "'s name is 1 to " + MAX_NAME + " characters.");
        }
        return stripped;
    }

    /**
     * The audience asked for, private when there is none.
     *
     * @param sharedWith the team it is shared with already, which its owner may have left since
     */
    public Audience checkedAudience(String thing, UUID user, Audience asked, UUID teamId, UUID sharedWith) {
        Audience audience = asked == null ? Audience.PRIVATE : asked;
        if ((audience == Audience.TEAM) != (teamId != null)) {
            throw new IllegalArgumentException("Name the team exactly when the " + thing + " is shared with one.");
        }
        if (teamId != null
                && !teamId.equals(sharedWith)
                && !access.of(user).teamPermissions().containsKey(teamId)) {
            throw new IllegalArgumentException("You can share a " + thing + " only with a team you belong to.");
        }
        return audience;
    }

    /** Whether a user who does not own it may open it. */
    public boolean opens(UUID user, Audience audience, UUID teamId) {
        return audience == Audience.EVERYONE
                || (teamId != null && access.of(user).teamPermissions().containsKey(teamId));
    }

    /** What stops a change by someone else: one they may open is refused, one they may not is not found. */
    public RuntimeException notOwned(String thing, UUID id, String name, boolean opens) {
        return opens
                ? new ResourceForbiddenException(
                        "owner", thing, name, "Only the owner of a " + thing + " can change or delete it.")
                : new NotFoundException(thing, id);
    }

    /** Records a write before it is made and its outcome after (ADR-0078). */
    public <T> T audited(
            String action, String targetType, String name, Map<String, Object> details, Supplier<T> write) {
        AuditEvent event = audit.begin(actors.resolve(), action, targetType, name, null, null, details, false);
        try {
            T result = write.get();
            audit.succeed(event, 1);
            return result;
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
    }
}
