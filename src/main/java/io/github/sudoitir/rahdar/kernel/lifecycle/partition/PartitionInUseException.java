package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

/** A partition could not be dropped or put back in the time a statement may wait for others, so nothing changed. */
public class PartitionInUseException extends RuntimeException {

    PartitionInUseException(String partition, Throwable cause) {
        super(
                "The table of " + partition + " is being read or written, so it stays as it is until the next run",
                cause);
    }
}
