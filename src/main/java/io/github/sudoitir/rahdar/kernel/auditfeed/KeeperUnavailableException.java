package io.github.sudoitir.rahdar.kernel.auditfeed;

/** A plugin that keeps audit records could not be asked. Its message has nothing that the plugin said. */
public final class KeeperUnavailableException extends RuntimeException {

    KeeperUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
