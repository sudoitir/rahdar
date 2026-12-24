package io.github.sudoitir.rahdar.feature.auditexport.wire;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DestinationAddressesTest {

    private final DestinationAddresses addresses = new DestinationAddresses();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "127.0.0.1",
                "127.8.9.10",
                "0.0.0.0",
                "169.254.169.254",
                "224.0.0.1",
                "239.255.255.250",
                "255.255.255.255",
                "100.100.100.200",
                "::1",
                "::",
                "fe80::1",
                "fe80::1%1",
                "ff02::1",
                "fd00:ec2::254",
                "::ffff:127.0.0.1",
                "::ffff:169.254.169.254",
                "::127.0.0.1",
                "::ffff:0:7f00:1",
                "64:ff9b::7f00:1",
                "64:ff9b::a9fe:a9fe",
                "64:ff9b:1::7f00:1",
                "2002:7f00:1::1",
                "2002:a9fe:a9fe::1",
                "2001:0:4136:e378:8000:63bf:3fff:fdd2",
                "fd12::5efe:7f00:1"
            })
    void theMachineItselfLinkLocalMulticastAndMetadataAreRefusedInEveryNotation(String address) {
        assertThatThrownBy(() -> addresses.require(InetAddress.getByName(address)))
                .isInstanceOf(AddressRefusedException.class);
        assertThatThrownBy(() -> addresses.requireAllowed("settings", address))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings: ")
                .hasMessageNotContaining(address);
    }

    /** Java turns the text of a mapped address into an IPv4 one, but not every way to make an address does. */
    @Test
    void aMappedAddressThatJavaLeftAsItIsIsRefusedToo() throws Exception {
        byte[] mapped = HexFormat.of().parseHex("00000000000000000000ffff7f000001");

        assertThatThrownBy(() -> addresses.require(Inet6Address.getByAddress(null, mapped, -1)))
                .isInstanceOf(AddressRefusedException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "10.0.0.1",
                "172.16.0.1",
                "192.168.1.1",
                "100.64.0.1",
                "8.8.8.8",
                "::ffff:10.0.0.1",
                "64:ff9b::a00:1",
                "2002:a00:1::1",
                "fd12::1",
                "2606:4700::1111"
            })
    void privateAndPublicAddressesAreAllowed(String address) {
        assertThatCode(() -> addresses.require(InetAddress.getByName(address))).doesNotThrowAnyException();
    }

    @Test
    void aNameWithoutAnAddressIsLookedAtWhenItIsConnectedTo() {
        assertThatCode(() -> addresses.requireAllowed("settings", "no-such-host.invalid"))
                .doesNotThrowAnyException();
    }

    @Test
    void aHindranceIsKnownWithoutConnecting() {
        ProxySelector before = ProxySelector.getDefault();
        try {
            ProxySelector.setDefault(new ProxySelector() {
                @Override
                public List<Proxy> select(URI uri) {
                    boolean outside = "8.8.8.8".equals(uri.getHost());
                    return List.of(
                            outside
                                    ? new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example", 1))
                                    : Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(URI uri, SocketAddress address, IOException e) {
                    // Nothing is connected.
                }
            });

            assertThat(addresses.hindrance(URI.create("https://127.0.0.1:8088")))
                    .isPresent();
            assertThat(addresses.hindrance(URI.create("https://8.8.8.8/")))
                    .hasValueSatisfying(reason -> assertThat(reason).contains("proxy"));
            assertThat(addresses.hindrance(URI.create("https://10.0.0.1/"))).isEmpty();
        } finally {
            ProxySelector.setDefault(before);
        }
    }
}
