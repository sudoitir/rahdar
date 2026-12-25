package io.github.sudoitir.rahdar.feature.boards;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of boards (ADR-0260). */
public final class BoardsProblems {

    public static final ProblemType NAME_TAKEN = ProblemType.define(
            "board-name-taken",
            "Board name already used",
            "The caller already has a board of this name. Choose another name, or change that board.",
            CONFLICT);

    public static final ProblemType TOO_MANY = ProblemType.define(
            "board-limit",
            "Too many boards",
            "The caller keeps as many boards as one user may. Delete one first.",
            CONFLICT);

    public static final ProblemType CHANGED = ProblemType.define(
            "board-changed",
            "The board was changed meanwhile",
            "The board is no longer the one the change was made to, so nothing was saved. Read it again and repeat the change.",
            CONFLICT);

    private BoardsProblems() {}
}
