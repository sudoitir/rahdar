package io.github.sudoitir.rahdar.feature.apitokens.web;

import io.github.sudoitir.rahdar.feature.apitokens.ApiTokenService;
import io.github.sudoitir.rahdar.feature.apitokens.web.TokenViews.CreateTokenRequest;
import io.github.sudoitir.rahdar.feature.apitokens.web.TokenViews.CreatedTokenView;
import io.github.sudoitir.rahdar.feature.apitokens.web.TokenViews.TokenView;
import io.github.sudoitir.rahdar.feature.apitokens.web.TokenViews.UsageView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.SessionAuthentication;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The tokens of a service account, managed by a signed-in administrator of users because the account cannot sign in. As in
 * {@link TokensController}, a key never manages keys.
 */
@RestController
@RequestMapping("/tokens/service-accounts/{accountId}")
@RequiredArgsConstructor
public class ServiceTokensController {

    private final ApiTokenService tokens;
    private final TokenViewAssembler views;
    private final SessionAuthentication sessions;

    @GetMapping
    public PagedView<TokenView> list(
            @PathVariable UUID accountId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(views.views(tokens.listOfService(accountId)), null);
    }

    @HeldResponse
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedTokenView create(
            @AuthenticationPrincipal RahdarPrincipal principal,
            @PathVariable UUID accountId,
            @Valid @RequestBody CreateTokenRequest request,
            HttpServletRequest req) {
        boolean verified = verified(principal, req);
        var minted = tokens.mintForService(
                accountId,
                principal.userId(),
                request.name(),
                request.expiresAt(),
                request.grants().stream().map(TokensController::toGrant).toList(),
                request.mcpTools() == null ? List.of() : request.mcpTools(),
                verified);
        return new CreatedTokenView(views.view(minted.entity()), minted.plaintext());
    }

    @HeldResponse
    @PostMapping("/{tokenId}/rotate")
    public CreatedTokenView rotate(
            @AuthenticationPrincipal RahdarPrincipal principal,
            @PathVariable UUID accountId,
            @PathVariable UUID tokenId,
            HttpServletRequest req) {
        var rotated = tokens.rotateOfService(accountId, principal.userId(), tokenId, verified(principal, req));
        return new CreatedTokenView(views.view(rotated.entity()), rotated.plaintext());
    }

    @GetMapping("/{tokenId}/usage")
    public UsageView usage(
            @PathVariable UUID accountId, @PathVariable UUID tokenId, @RequestParam(defaultValue = "7") int days) {
        return TokenViewAssembler.usage(tokens.usageOfService(accountId, tokenId, TokenViewAssembler.period(days)));
    }

    @DeleteMapping("/{tokenId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(
            @AuthenticationPrincipal RahdarPrincipal principal,
            @PathVariable UUID accountId,
            @PathVariable UUID tokenId) {
        TokensController.requireSession(principal);
        tokens.revokeOfService(accountId, tokenId);
    }

    /** Whether this signed-in session verified a second factor; refuses a key. */
    private boolean verified(RahdarPrincipal principal, HttpServletRequest req) {
        TokensController.requireSession(principal);
        return sessions.facts(req)
                        .orElseThrow(() ->
                                new SessionRequiredException("Sign in to Rahdar in your browser to manage API keys."))
                        .mfaVerifiedAt()
                != null;
    }
}
