package io.github.sudoitir.rahdar.kernel.preferences.web;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.preferences.PreferenceService;
import io.github.sudoitir.rahdar.kernel.preferences.PreferencesProblems;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's own preferences. Every call acts on the caller's and nobody else's. */
@RestController
@RequestMapping("/me/preferences")
@RequiredArgsConstructor
public class PreferenceController {

    private final PreferenceService preferences;

    @GetMapping
    public PreferenceViews.PreferencesView read(@AuthenticationPrincipal RahdarPrincipal me) {
        return new PreferenceViews.PreferencesView(me.userId(), preferences.of(me.userId()));
    }

    @PatchMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(
            @AuthenticationPrincipal RahdarPrincipal me, @RequestBody PreferenceViews.PreferencesRequest request) {
        if (request.values() == null) {
            throw new IllegalArgumentException("Give the values to set.");
        }
        if (request.userId() != null && !request.userId().equals(me.userId())) {
            throw new ConflictException(
                    PreferencesProblems.OTHER_ACCOUNT, "Another user is signed in now, so nothing was changed.");
        }
        preferences.put(me.userId(), request.values());
    }
}
