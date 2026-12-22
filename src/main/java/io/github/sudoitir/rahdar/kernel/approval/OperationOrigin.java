package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.AuthKind;

/** Where a change was asked for. A label for people; it grants nothing. */
public enum OperationOrigin {
    CONSOLE,
    API,
    AGENT,
    /** No signed-in user: Rahdar or a plugin did it on its own. */
    SYSTEM;

    static OperationOrigin of(AuthKind kind) {
        return switch (kind) {
            case SESSION -> CONSOLE;
            case TOKEN -> API;
            case AGENT -> AGENT;
        };
    }
}
