package io.github.sudoitir.rahdar.feature.requests.web;

import io.github.sudoitir.rahdar.feature.requests.RequestService;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.AccessRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.AnswerRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.NewRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.RequestView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Requests for topics and queues: the caller's own, and those they may answer. */
@RestController
@RequestMapping("/requests")
@RequiredArgsConstructor
public class RequestController {

    private static final int MAX_SIZE = 200;

    private final RequestService requests;

    @GetMapping
    public PagedView<RequestView> list(
            @RequestParam(defaultValue = "true") boolean open,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size) {
        return requests.list(open, Math.max(1, page), Math.clamp(size, 1, MAX_SIZE));
    }

    @GetMapping("/{id}")
    public RequestView read(@PathVariable long id) {
        return requests.read(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RequestView ask(@Valid @RequestBody NewRequest request) {
        return requests.ask(request);
    }

    /** Says that it was created, or why it will not be. It creates nothing itself. */
    @PostMapping("/{id}/answer")
    public RequestView answer(@PathVariable long id, @Valid @RequestBody AnswerRequest answer) {
        return requests.answer(id, answer);
    }

    /** Gives the team that asked a role on this one name, as a share of the team that owns it. */
    @HeldResponse
    @PostMapping("/{id}/access")
    public RequestView give(@PathVariable long id, @Valid @RequestBody AccessRequest access) {
        return requests.give(id, access.roleId());
    }

    /** The caller's teams: those they can ask for access for. */
    @GetMapping("/teams")
    public PagedView<TeamRef> teams() {
        return requests.myTeams();
    }

    @PostMapping("/{id}/withdraw")
    public RequestView withdraw(@PathVariable long id) {
        return requests.withdraw(id);
    }
}
