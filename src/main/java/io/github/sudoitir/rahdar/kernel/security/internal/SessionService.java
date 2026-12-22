package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.SessionAuthentication;
import io.github.sudoitir.rahdar.kernel.security.SessionFacts;
import io.github.sudoitir.rahdar.kernel.security.internal.SessionOperations.EndAllSessions;
import io.github.sudoitir.rahdar.kernel.security.internal.SessionOperations.EndSession;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.web.SessionViews.AccountSessionView;
import io.github.sudoitir.rahdar.kernel.security.web.SessionViews.EndedSessionsView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Lists and ends a user's sessions (ADR-0145), through Spring Session's principal-name index. A
 * session is named by a handle, the first 32 hex characters of the SHA-256 of its identifier, so
 * the identifier itself, which is the credential, is never handed out. Ending the caller's own
 * current session is signing out. Ending another is audited as {@code SESSION_END}, naming the
 * caller as actor and the session's user as target.
 */
@Service
@RequiredArgsConstructor
public class SessionService {

    private static final int HANDLE_BYTES = 16;
    private static final String USER_ADMIN =
            "@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)";

    private final FindByIndexNameSessionRepository<? extends Session> store;
    private final SessionAuthentication sessions;
    private final SessionTerminator terminator;
    private final LoginService logins;
    private final AppUserRepository users;
    private final AdministrationAudit audit;
    private final OperationGate gate;

    /** The handle of a session identifier. */
    public static String handle(String sessionId) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, HANDLE_BYTES);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is guaranteed by the JDK", e);
        }
    }

    public List<AccountSessionView> listOwn(String username, HttpServletRequest request) {
        return list(username, request);
    }

    @PreAuthorize(USER_ADMIN)
    public List<AccountSessionView> listOf(UUID userId, HttpServletRequest request) {
        return list(usernameOf(userId), request);
    }

    @Transactional
    public void endOwn(String username, String handle, HttpServletRequest request, HttpServletResponse response) {
        end(username, handle, request, response);
    }

    /** Ends a session of any user: recorded as the operation {@code user.session.end}, which is never held. */
    @PreAuthorize(USER_ADMIN)
    public void endOf(UUID userId, String handle, HttpServletRequest request, HttpServletResponse response) {
        String username = usernameOf(userId);
        requireSession(username, handle);
        gatedEnd(new EndSession(userId, handle), () -> end(username, handle, request, response));
    }

    @PreAuthorize(USER_ADMIN)
    public void replay(EndSession p) {
        String username = usernameOf(p.userId());
        gatedEnd(p, () -> endByHandle(username, p.handle()));
    }

    @Gated("user.session.end")
    private void gatedEnd(EndSession p, Runnable end) {
        gate.run(Operation.of(p), () -> {
            end.run();
            return null;
        });
    }

    /** What ending this session by its type changes; one's own current session ends by signing out instead. */
    @PreAuthorize(USER_ADMIN)
    public EndSession planEnd(UUID userId, String handle) {
        if (handle.equals(currentHandle())) {
            throw new IllegalArgumentException("This is the session you are using. Sign out to end it.");
        }
        requireSession(usernameOf(userId), handle);
        return new EndSession(userId, handle);
    }

    @PreAuthorize(USER_ADMIN)
    public void requireOpen(EndSession p) {
        requireSession(usernameOf(p.userId()), p.handle());
    }

    /** Every session of the caller except the one making the request. */
    @Transactional
    public EndedSessionsView endOtherOwn(String username, HttpServletRequest request) {
        return endAllExcept(username, handle(currentId(request)));
    }

    /** Every session of the user, except the one making the request when it is theirs. */
    @PreAuthorize(USER_ADMIN)
    public EndedSessionsView endAllOf(UUID userId, HttpServletRequest request) {
        return gatedEndAll(planEndAll(userId, handle(currentId(request))));
    }

    @PreAuthorize(USER_ADMIN)
    public void replay(EndAllSessions p) {
        gatedEndAll(p);
    }

    /** Recorded as the operation {@code user.session.end-all}, which is never held. */
    @Gated("user.session.end-all")
    private EndedSessionsView gatedEndAll(EndAllSessions p) {
        return gate.run(Operation.of(p), () -> endAllExcept(usernameOf(p.userId()), p.exceptHandle()));
    }

    /** What ending the user's sessions by its type changes. */
    @PreAuthorize(USER_ADMIN)
    public EndAllSessions planEndAll(UUID userId) {
        return planEndAll(userId, currentHandle());
    }

    @PreAuthorize(USER_ADMIN)
    public long countOpen(EndAllSessions p) {
        return idsExcept(usernameOf(p.userId()), p.exceptHandle()).size();
    }

    private EndAllSessions planEndAll(UUID userId, String currentHandle) {
        boolean own = store.findByPrincipalName(usernameOf(userId)).keySet().stream()
                .anyMatch(id -> handle(id).equals(currentHandle));
        return new EndAllSessions(userId, own ? currentHandle : null);
    }

    private List<AccountSessionView> list(String username, HttpServletRequest request) {
        String currentId = currentId(request);
        // Only the ids come from the per-user lookup. Its query joins sessions to their attributes with no ORDER BY
        // and Spring Session's reader assumes one session's rows are adjacent, so on PostgreSQL a session whose
        // rows interleave with another's comes back without some of its attributes (its facts) and would be
        // dropped from the list. Reading each session by its own id has one session's rows only.
        return store.findByPrincipalName(username).keySet().stream()
                .map(id -> {
                    Session stored = store.findById(id);
                    return stored == null ? null : view(id, stored, id.equals(currentId), request);
                })
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(AccountSessionView::current)
                        .reversed()
                        .thenComparing(AccountSessionView::lastActivityAt, Comparator.reverseOrder()))
                .toList();
    }

    /** A session that has no facts is one the next request ends anyway, so it is not listed. */
    private AccountSessionView view(String id, Session stored, boolean current, HttpServletRequest request) {
        // The current session is read from the request, which has the activity the store has not seen yet.
        SessionFacts facts = current
                ? sessions.facts(request).orElse(null)
                : stored.<SessionFacts>getAttribute(SessionAuthentication.FACTS_ATTRIBUTE);
        if (facts == null) {
            return null;
        }
        Instant lastActivityAt =
                current ? sessions.lastActivityAt(request).orElse(facts.signedInAt()) : lastActivityOf(stored, facts);
        return new AccountSessionView(
                handle(id), facts.signedInAt(), lastActivityAt, facts.clientAddress(), facts.userAgent(), current);
    }

    private static Instant lastActivityOf(Session stored, SessionFacts facts) {
        Instant last = stored.getAttribute(SessionAuthentication.LAST_ACTIVITY_AT);
        return last != null ? last : facts.signedInAt();
    }

    private void end(String username, String handle, HttpServletRequest request, HttpServletResponse response) {
        // A session named under someone else's account is not theirs, the caller's own included.
        requireSession(username, handle);
        if (isCurrent(handle, request)) {
            logins.logout(request, response);
            return;
        }
        endByHandle(username, handle);
    }

    private void endByHandle(String username, String handle) {
        terminator.delete(requireSession(username, handle));
        audit.changed("SESSION_END", "user", username, Map.of("handle", handle));
    }

    private String requireSession(String username, String handle) {
        return store.findByPrincipalName(username).keySet().stream()
                .filter(candidate -> handle(candidate).equals(handle))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("session", handle));
    }

    private List<String> idsExcept(String username, String exceptHandle) {
        return store.findByPrincipalName(username).keySet().stream()
                .filter(id -> !handle(id).equals(exceptHandle))
                .toList();
    }

    private EndedSessionsView endAllExcept(String username, String exceptHandle) {
        List<String> ids = idsExcept(username, exceptHandle);
        for (String id : ids) {
            terminator.delete(id);
            audit.changed("SESSION_END", "user", username, Map.of("handle", handle(id)));
        }
        return new EndedSessionsView(ids.size());
    }

    private static boolean isCurrent(String handle, HttpServletRequest request) {
        return handle.equals(handle(currentId(request)));
    }

    /** The handle of the session behind the request this thread serves, or {@code null} without one. */
    private static String currentHandle() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? handle(currentId(attributes.getRequest()))
                : null;
    }

    private static String currentId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? "" : session.getId();
    }

    private String usernameOf(UUID userId) {
        return users.findById(userId)
                .orElseThrow(() -> new NotFoundException("user", userId))
                .getUsername();
    }
}
