package io.github.sudoitir.rahdar.feature.requests;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.requests.ResourceRequest.State;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.AnswerRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.NewRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.RequestCluster;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.RequestView;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.inbox.Inbox;
import io.github.sudoitir.rahdar.kernel.inbox.InboxService;
import io.github.sudoitir.rahdar.kernel.inbox.Notice;
import io.github.sudoitir.rahdar.kernel.inbox.Notice.Severity;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionHolders;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourcePattern;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.security.TeamShared;
import io.github.sudoitir.rahdar.kernel.security.TeamSharing;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.ResourceCreated;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Requests for topics and queues. Anyone who sees a cluster may ask for a name on it; whoever may create that name
 * answers. An answer only records what was decided, so a request never lets anyone do what they otherwise could not.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RequestService {

    /** So that one person cannot fill everyone's inbox. */
    static final int MAX_OPEN = 50;

    // ponytail: the newest of each state are filtered in memory, because who may answer is not a question for SQL.
    private static final int SCAN = 5_000;

    private static final int TITLE_NAME = 100;

    private final ResourceRequests requests;
    private final ClusterDirectory clusters;
    private final ClusterKinds kinds;
    private final CreationRules rules;
    private final ClusterAccessGuard access;
    private final PermissionResolver permissions;
    private final PermissionHolders holders;
    private final TeamSharing sharing;
    private final TeamIndex teams;
    private final ActorResolver actors;
    private final AuditService audit;
    private final AuditedChange changes;
    private final InboxService inbox;

    /** Those the caller made or may answer, newest first. */
    public PagedView<RequestView> list(boolean open, int page, int size) {
        UUID me = me();
        Map<UUID, List<KindInfo>> known = new HashMap<>();
        List<ResourceRequest> shown = requests.newest(open, SCAN).stream()
                .filter(r -> isMine(r, me) || mayAnswer(r, kindsOf(known, r)))
                .filter(r -> permissions.canSeeCluster(r.clusterId()))
                .toList();
        int from = (int) Math.min((long) (page - 1) * size, shown.size());
        int to = Math.min(from + size, shown.size());
        Map<UUID, String> names = clusters.clusters().stream()
                .collect(Collectors.toMap(RegisteredCluster::getId, RegisteredCluster::getName));
        return new PagedView<>(
                shown.subList(from, to).stream()
                        .map(r -> view(r, me, kindsOf(known, r), names.getOrDefault(r.clusterId(), "")))
                        .toList(),
                page,
                size,
                (long) shown.size(),
                to < shown.size());
    }

    public RequestView read(long id) {
        return view(visible(id));
    }

    /** Asks for a name, and tells those who may create it. */
    public RequestView ask(NewRequest asked) {
        UUID clusterId = asked.clusterId();
        access.requireVisible(clusterId);
        String name = asked.name().strip();
        KindInfo kind = kinds.registered(clusterId).stream()
                .filter(k -> k.id().value().equals(asked.kind()))
                .filter(k -> typeOf(k) != null)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("kind: this cluster has no such kind to ask for."));
        boolean forAccess = Boolean.TRUE.equals(asked.access());
        Actor actor = actors.resolve();
        requireSession();
        UUID team = null;
        if (forAccess) {
            requireOneName(name);
            team = teamFor(actor.userId(), asked.teamId());
            if (teams.ownerOf(clusterId, new ResourceRef(typeOf(kind), name))
                    .filter(team::equals)
                    .isPresent()) {
                throw new IllegalArgumentException("name: this team owns the name already.");
            }
        } else {
            rules.requireName(clusterId, "name", name);
        }
        UUID accessFor = team;
        AuditEvent event = begin(actor, "REQUEST_CREATE", clusterId, typeOf(kind), name, Map.of("access", forAccess));
        long id = changes.run(event, () -> {
            if (requests.openOf(actor.userId()) >= MAX_OPEN) {
                throw new ConflictException(
                        RequestsProblems.REQUEST_REPEATED, "You have " + MAX_OPEN + " open requests already.");
            }
            long opened = requests.open(
                            clusterId,
                            typeOf(kind),
                            kind.id().value(),
                            name,
                            asked.reason().strip(),
                            actor.userId(),
                            actor.displayName(),
                            accessFor)
                    .orElseThrow(() -> new ConflictException(
                            RequestsProblems.REQUEST_REPEATED, "You already have an open request for " + name + "."));
            announce(requests.find(opened).orElseThrow(), actor);
            return opened;
        });
        return view(requests.find(id).orElseThrow(() -> missing(id)));
    }

    /** The caller's teams; an API key has none here. */
    public PagedView<TeamRef> myTeams() {
        UUID me = me();
        List<TeamRef> mine = me == null ? List.of() : sharing.teamsOf(me);
        return new PagedView<>(mine, 1, Math.max(1, mine.size()), (long) mine.size(), false);
    }

    private UUID teamFor(UUID userId, UUID wanted) {
        List<TeamRef> mine = sharing.teamsOf(userId);
        if (wanted == null && mine.size() > 1) {
            throw new IllegalArgumentException("teamId: say which of your teams the access is for.");
        }
        return mine.stream()
                .map(TeamRef::id)
                .filter(id -> wanted == null || id.equals(wanted))
                .findFirst()
                .orElseThrow(() -> new ConflictException(
                        RequestsProblems.REQUEST_NEEDS_TEAM,
                        "Access is given to a team, and you are not in " + (wanted == null ? "any." : "that one.")));
    }

    /** The share is made for this text as a pattern, so a wildcard would give more than the one name. */
    private static void requireOneName(String name) {
        if (name.contains("*") || name.contains("#")) {
            throw new IllegalArgumentException("name: name one topic or queue, without wildcards.");
        }
        try {
            ResourcePattern.parse(name);
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("name: words must be separated by a single dot.");
        }
    }

    /**
     * Gives the team that asked a role on the one name. The share closes the request, so one that waits for an approval
     * leaves the request open until it is approved.
     */
    public RequestView give(long id, UUID roleId) {
        ResourceRequest request = visible(id);
        if (!request.access()) {
            throw new IllegalArgumentException("This request asks to create a name, not for access.");
        }
        requireMayAnswer(request);
        if (request.state() != State.OPEN) {
            throw new ConflictException(RequestsProblems.REQUEST_CLOSED, "This request was closed already.");
        }
        if (request.team() == null) {
            throw new ConflictException(
                    RequestsProblems.REQUEST_NEEDS_TEAM, "The team that asked is gone. Decline the request.");
        }
        UUID owner = teams.ownerOf(request.clusterId(), ref(request))
                .orElseThrow(() -> new ConflictException(
                        RequestsProblems.REQUEST_UNANSWERABLE,
                        "No team owns " + request.name() + ", so nobody can share it. Give it to a team first."));
        sharing.share(request.clusterId(), owner, ref(request), request.team().id(), roleId);
        return view(requests.find(id).orElseThrow(() -> missing(id)));
    }

    /** A share answers every open request of that team it covers, whoever made it and wherever. */
    @EventListener
    void onShared(TeamShared shared) {
        try {
            requests.openAccessOf(shared.clusterId(), shared.targetTeamId()).stream()
                    .filter(r -> shared.covers(r.type(), r.name()))
                    .forEach(r -> closeGiven(r, shared.roleName()));
        } catch (RuntimeException e) {
            log.warn("Could not read the requests a share answers on cluster {}", shared.clusterId(), e);
        }
    }

    /** One that was closed meanwhile does not keep the others open. */
    private void closeGiven(ResourceRequest request, String roleName) {
        try {
            close(request, State.DONE, "Role: " + roleName + ".");
        } catch (RuntimeException e) {
            log.warn("Could not close request {}, which a share answers", request.id(), e);
        }
    }

    private void requireMayAnswer(ResourceRequest request) {
        if (request.access()) {
            sharing.requireMayShare(request.clusterId(), ref(request));
        }
    }

    /** Closes a request as done or declined. The caller must be allowed to create what it asks for. */
    public RequestView answer(long id, AnswerRequest answer) {
        ResourceRequest request = visible(id);
        requireMayAnswer(request);
        if (request.access() && answer.done()) {
            throw new IllegalArgumentException("done: give the access itself; that closes the request.");
        }
        List<KindInfo> known = kinds.registered(request.clusterId());
        if (!mayAnswer(request, known)) {
            if (wholeCluster(request, known)) {
                access.requireCluster(request.clusterId(), permission(request.type()));
            }
            access.requireCreate(request.clusterId(), ref(request), permission(request.type()));
        }
        String note = answer.note() == null || answer.note().isBlank()
                ? null
                : answer.note().strip();
        if (!answer.done() && note == null) {
            throw new IllegalArgumentException("note: say why it is declined.");
        }
        return close(request, answer.done() ? State.DONE : State.DECLINED, note);
    }

    /** Whoever creates the name has done what was asked. The resource is there already, so a failure is only logged. */
    @EventListener
    void onCreated(ResourceCreated created) {
        try {
            requests.openFor(created.clusterId(), created.type(), created.name())
                    .forEach(r -> close(r, State.DONE, null));
        } catch (RuntimeException e) {
            log.warn("Could not close the requests for a name created on cluster {}", created.clusterId(), e);
        }
    }

    /** Takes back one's own request. */
    public RequestView withdraw(long id) {
        requireSession();
        ResourceRequest request = visible(id);
        if (!isMine(request, me())) {
            throw missing(id);
        }
        return close(request, State.WITHDRAWN, null);
    }

    private RequestView close(ResourceRequest request, State state, String note) {
        Actor actor = actors.resolve();
        Map<String, Object> params = new HashMap<>();
        params.put("request", request.id());
        params.put("state", state.name());
        AuditEvent event = begin(actor, "REQUEST_ANSWER", request.clusterId(), request.type(), request.name(), params);
        changes.run(event, () -> {
            if (!requests.close(request.id(), state, actor.displayName(), note)) {
                throw new ConflictException(RequestsProblems.REQUEST_CLOSED, "This request was closed already.");
            }
            String outcome =
                    (request.access() ? "access to " : "") + shortName(request) + ": " + outcome(request, state);
            inbox.resolve(RequestsModule.ID, key(request), "Request for " + outcome);
            if (request.requestedBy() != null && !isMine(request, actor.userId())) {
                Severity severity = state == State.DONE ? Severity.SUCCESS : Severity.WARNING;
                inbox.post(
                        RequestsModule.ID,
                        notice("request.answered", severity, "Your request for " + outcome, note, request, "answer:"),
                        List.of(request.requestedBy()));
            }
            return state;
        });
        return view(requests.find(request.id()).orElseThrow(() -> missing(request.id())));
    }

    /**
     * Tells the members of the team that owns the name who may create it. With none of them there, everyone else who may
     * create it is told, so that a name with an owner does not reach every administrator; they still see it listed.
     */
    private void announce(ResourceRequest request, Actor by) {
        if (request.access()) {
            announceAccess(request, by);
            return;
        }
        String permission = permission(request.type());
        int limit = Inbox.MAX_RECIPIENTS + 1;
        boolean whole = wholeCluster(request, kinds.registered(request.clusterId()));
        List<UUID> told = whole
                ? List.of()
                : others(holders.ownersHolding(request.clusterId(), ref(request), permission, limit), by);
        if (told.isEmpty()) {
            told = others(
                    whole
                            ? holders.holders(request.clusterId(), permission, limit)
                            : holders.holders(request.clusterId(), ref(request), permission, limit),
                    by);
        }
        if (told.isEmpty()) {
            throw new ConflictException(
                    RequestsProblems.REQUEST_UNANSWERABLE, "Nobody else may create " + request.name() + " here.");
        }
        tell(told, by.displayName() + " asks for " + shortName(request), request);
    }

    /** Tells the admins of the owning team, or the user administrators when it has no other or no team owns the name. */
    private void announceAccess(ResourceRequest request, Actor by) {
        int limit = Inbox.MAX_RECIPIENTS + 1;
        List<UUID> told = others(sharing.ownersWhoMayShare(request.clusterId(), ref(request), limit), by);
        if (told.isEmpty()) {
            told = others(holders.holders(null, Permissions.USER_ADMIN, limit), by);
        }
        if (told.isEmpty()) {
            throw new ConflictException(RequestsProblems.REQUEST_UNANSWERABLE, "Nobody else may give access here.");
        }
        tell(told, by.displayName() + " asks for access to " + shortName(request), request);
    }

    private void tell(List<UUID> users, String title, ResourceRequest request) {
        inbox.post(
                RequestsModule.ID,
                notice("request.new", Severity.INFO, title, request.reason(), request, "request:"),
                users);
    }

    private static List<UUID> others(List<UUID> users, Actor by) {
        return users.stream()
                .filter(id -> !id.equals(by.userId()))
                .limit(Inbox.MAX_RECIPIENTS)
                .toList();
    }

    private static Notice notice(
            String kind, Severity severity, String title, String body, ResourceRequest request, String key) {
        String line = title.length() > Notice.MAX_TITLE ? title.substring(0, Notice.MAX_TITLE - 1) + "…" : title;
        return new Notice(kind, severity, line, body, "/requests?open=" + request.id(), key + request.id(), null, null);
    }

    private static String key(ResourceRequest request) {
        return "request:" + request.id();
    }

    private static String shortName(ResourceRequest request) {
        String name = request.name();
        return name.length() > TITLE_NAME ? name.substring(0, TITLE_NAME - 1) + "…" : name;
    }

    private static String outcome(ResourceRequest request, State state) {
        return switch (state) {
            case DONE -> request.access() ? "given" : "created";
            case DECLINED -> "declined";
            case WITHDRAWN -> "withdrawn";
            case OPEN -> "open";
        };
    }

    private AuditEvent begin(
            Actor actor, String action, UUID clusterId, ResourceType type, String name, Map<String, Object> params) {
        return audit.begin(actor, action, type.name(), name, clusterId, null, params, false);
    }

    /** One the caller made or may answer; any other does not exist for them. */
    private ResourceRequest visible(long id) {
        ResourceRequest request = requests.find(id).orElseThrow(() -> missing(id));
        boolean theirs = isMine(request, me()) || mayAnswer(request, kinds.registered(request.clusterId()));
        if (!theirs || !permissions.canSeeCluster(request.clusterId())) {
            throw missing(id);
        }
        return request;
    }

    private static NotFoundException missing(long id) {
        return new NotFoundException("Request", id);
    }

    /** The signed-in user, or null for an API key: a key acts by its own grants and is not its owner here. */
    private UUID me() {
        Actor actor = actors.resolve();
        return actor.tokenName() == null ? actor.userId() : null;
    }

    private void requireSession() {
        if (me() == null) {
            throw new SessionRequiredException("Sign in to ask for a topic or queue, or to withdraw a request.");
        }
    }

    private static boolean isMine(ResourceRequest request, UUID me) {
        return me != null && me.equals(request.requestedBy());
    }

    private boolean mayAnswer(ResourceRequest request, List<KindInfo> known) {
        if (request.access()) {
            return sharing.mayShare(request.clusterId(), ref(request));
        }
        String permission = permission(request.type());
        return permissions.can(request.clusterId(), permission)
                || !wholeCluster(request, known) && permissions.can(request.clusterId(), ref(request), permission);
    }

    /** A name inside a namespace, such as a virtual host, is created only with the permission on the whole cluster. */
    private static boolean wholeCluster(ResourceRequest request, List<KindInfo> known) {
        return ResourceIds.inNamespace(
                known, new ResourceId(KindId.of(request.kind()), ResourcePath.of(request.name())));
    }

    private static ResourceRef ref(ResourceRequest request) {
        return new ResourceRef(request.type(), request.name());
    }

    private static String permission(ResourceType type) {
        return type == ResourceType.DESTINATION
                ? ResourcePermissions.DESTINATION_CREATE
                : ResourcePermissions.SUBSCRIPTION_CREATE;
    }

    private static ResourceType typeOf(KindInfo kind) {
        if (kind.resourceClass() == ResourceClass.DESTINATION) {
            return ResourceType.DESTINATION;
        }
        return kind.resourceClass() == ResourceClass.SUBSCRIPTION ? ResourceType.SUBSCRIPTION : null;
    }

    private List<KindInfo> kindsOf(Map<UUID, List<KindInfo>> known, ResourceRequest request) {
        return known.computeIfAbsent(request.clusterId(), kinds::registered);
    }

    private RequestView view(ResourceRequest request) {
        return view(
                request,
                me(),
                kinds.registered(request.clusterId()),
                clusters.cluster(request.clusterId())
                        .map(RegisteredCluster::getName)
                        .orElse(""));
    }

    private RequestView view(ResourceRequest r, UUID me, List<KindInfo> known, String clusterName) {
        boolean mayAnswer = mayAnswer(r, known);
        // Who owns the name would tell the asker that someone does.
        TeamRef owner = r.access() && mayAnswer
                ? teams.ownerTeamOf(r.clusterId(), ref(r)).orElse(null)
                : null;
        return new RequestView(
                r.id(),
                new RequestCluster(r.clusterId(), clusterName),
                r.type(),
                r.kind(),
                ResourceIds.labelOrId(known, KindId.of(r.kind())).singular(),
                r.name(),
                r.reason(),
                r.requestedByName(),
                r.requestedAt(),
                r.state().name(),
                r.answeredByName(),
                r.answeredAt(),
                r.answer(),
                isMine(r, me),
                mayAnswer,
                r.access(),
                r.team(),
                owner);
    }
}
