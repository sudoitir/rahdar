package io.github.sudoitir.rahdar.platform.broker;

/** A relay between two clusters failed, and it is known on which side. */
public class RelayFailedException extends BrokerConnectionException {

    public enum Side {
        SOURCE,
        TARGET
    }

    private final Side side;

    RelayFailedException(Side side, BrokerConnectionException failure) {
        super(failure);
        this.side = side;
    }

    public Side side() {
        return side;
    }
}
