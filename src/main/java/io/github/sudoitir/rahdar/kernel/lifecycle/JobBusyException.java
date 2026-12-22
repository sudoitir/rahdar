package io.github.sudoitir.rahdar.kernel.lifecycle;

/** A job that was asked to run is running, or ended a moment ago. */
public class JobBusyException extends RuntimeException {

    JobBusyException() {
        super("The job is running, or ended within the last five minutes.");
    }
}
