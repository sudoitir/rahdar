package io.github.sudoitir.rahdar.kernel.core;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Marks a request whose change was sent and not confirmed. Its answer is a server error, but unlike any other one
 * the change may have happened: a repeat with the same {@code Idempotency-Key} gets this answer again instead of
 * running the change a second time.
 */
public final class UnknownOutcome {

    private static final String ATTRIBUTE = UnknownOutcome.class.getName();

    private UnknownOutcome() {}

    public static void mark(HttpServletRequest request) {
        request.setAttribute(ATTRIBUTE, Boolean.TRUE);
    }

    public static boolean marked(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) != null;
    }
}
