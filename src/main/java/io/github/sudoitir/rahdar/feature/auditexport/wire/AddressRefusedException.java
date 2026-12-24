package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.io.IOException;

/** The address is not one an audit destination may have ({@link DestinationAddresses}). */
final class AddressRefusedException extends IOException {

    static final String MESSAGE = "The host has an address that audit records are not sent to: this machine itself, a"
            + " link-local or multicast address, or the metadata service of a cloud.";

    AddressRefusedException() {
        super(MESSAGE);
    }
}
