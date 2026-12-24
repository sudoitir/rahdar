package io.github.sudoitir.rahdar.kernel.security.web;

import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import io.github.sudoitir.rahdar.kernel.security.internal.ServiceAccountService;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.CreateServiceAccountRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.ServiceAccountView;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Accounts for pipelines and scripts, which nobody can sign in to. Every call needs {@code user:admin}. Give one roles, or
 * disable it, through {@link UsersController}.
 */
@RestController
@RequestMapping("/service-accounts")
@RequiredArgsConstructor
public class ServiceAccountsController {

    private final ServiceAccountService accounts;

    @GetMapping
    public PagedView<ServiceAccountView> list(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(accounts.list(), null);
    }

    @HeldResponse
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ServiceAccountView create(
            @AuthenticationPrincipal RahdarPrincipal principal,
            @Valid @RequestBody CreateServiceAccountRequest request) {
        // The person who creates it may not approve what it asks for, so it has to be known who they are.
        if (principal instanceof TokenPrincipal) {
            throw new SessionRequiredException("Sign in to Rahdar in your browser to create a service account.");
        }
        return accounts.create(request.name());
    }
}
