package io.github.sudoitir.rahdar.kernel.security;

import java.util.function.Supplier;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Runs work with no signed-in caller on the thread, then puts the caller back. For a result that is kept and served to
 * other callers, which must never be built with the permissions of whoever happened to ask first: whatever it reads
 * has to be a read that checks nothing, and a read that does check fails here instead of leaking.
 */
public final class NoCaller {

    private NoCaller() {}

    public static <T> T run(Supplier<T> body) {
        SecurityContext caller = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try {
            return body.get();
        } finally {
            SecurityContextHolder.setContext(caller);
        }
    }
}
