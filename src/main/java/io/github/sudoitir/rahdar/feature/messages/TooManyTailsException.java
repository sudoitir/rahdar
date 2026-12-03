package io.github.sudoitir.rahdar.feature.messages;

/** A user already follows as many topics as they may at once (ADR-0241). */
public class TooManyTailsException extends RuntimeException {

    public TooManyTailsException(int cap) {
        super("You already follow " + cap + " topics, the most at once. Stop following one, then follow this one.");
    }
}
