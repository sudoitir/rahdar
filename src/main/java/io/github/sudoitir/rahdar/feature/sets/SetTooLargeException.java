package io.github.sudoitir.rahdar.feature.sets;

/** A request that is larger than a set and its values can be. */
public class SetTooLargeException extends RuntimeException {

    public SetTooLargeException(int most) {
        super("The request is larger than " + most + " bytes, so it was not read. Split the set into several.");
    }
}
