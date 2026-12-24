package io.github.sudoitir.rahdar.kernel.views;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of saved views (ADR-0260). */
public final class ViewsProblems {

    public static final ProblemType NAME_TAKEN = ProblemType.define(
            "view-name-taken",
            "Name already used",
            "The caller already has a saved view of this name on this page. Choose another name, or change that view.",
            CONFLICT);

    public static final ProblemType TOO_MANY = ProblemType.define(
            "view-limit",
            "Too many saved views",
            "The caller keeps as many saved views as one user may. Delete one first.",
            CONFLICT);

    private ViewsProblems() {}
}
