package io.github.sudoitir.rahdar.kernel.preferences;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of an account's preferences (ADR-0260). */
public final class PreferencesProblems {

    public static final ProblemType OTHER_ACCOUNT = ProblemType.define(
            "preferences-other-account",
            "Another user is signed in",
            "The request names a user who is not the one signed in now, so nothing was changed. Read the preferences again.",
            CONFLICT);

    private PreferencesProblems() {}
}
