package io.github.sudoitir.rahdar.kernel.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AddressSecretsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    http://ops:example@broker:8161/jolokia     | http://broker:8161/jolokia
                    http://ops@broker:8161/jolokia             | http://broker:8161/jolokia
                    http://ops:exa^mple@artemis_1:8161/jolokia | http://artemis_1:8161/jolokia
                    http://ops:exa@mple@broker:8161            | http://broker:8161
                    http://ops:exa/mple@broker:8161/jolokia    | http://broker:8161/jolokia
                    http://ops:exa//mple@broker:8161           | http://broker:8161
                    http://ops:exa?mple#@broker:8161           | http://broker:8161
                    http://ops:example@[::1]:8161              | http://[::1]:8161
                    ops:example@broker:9092                    | broker:9092
                    SASL_SSL://ops:example@broker:9092         | SASL_SSL://broker:9092
                    ops:exa//mple@broker:9092                  | broker:9092
                    //ops:example@broker                       | //broker
                    """)
    void anAccountIsSeenAndLeftOut(String address, String without) {
        assertThat(AddressSecrets.hasAccount(address)).isTrue();
        assertThat(AddressSecrets.withoutAccount(address)).isEqualTo(without);
        assertThat(AddressSecrets.withoutSecrets(address)).isEqualTo(without);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "broker",
                "broker:9092",
                "http://broker:8081/subjects?owner=a@b",
                "http://broker:8081/teams/@ops",
                "http://broker/teams/@ops",
                "http://[::1]:8081/teams/@ops",
                "(tcp://a:61616,tcp://b:61616)?ha=true",
                "https://{host}:8443/console"
            })
    void anAddressWithoutAnAccountStaysAsItIs(String address) {
        assertThat(AddressSecrets.hasAccount(address)).isFalse();
        assertThat(AddressSecrets.withoutSecrets(address)).isEqualTo(address);
    }

    @Test
    void aPasswordOrATokenAmongTheParametersIsMasked() {
        assertThat(AddressSecrets.withoutSecrets("https://registry/v1?team=a&access_token=example&x=1"))
                .isEqualTo("https://registry/v1?team=a&access_token=[redacted]&x=1");
        assertThat(AddressSecrets.withoutSecrets("tcp://a:61616?trustStorePassword=exa,mple"))
                .isEqualTo("tcp://a:61616?trustStorePassword=[redacted]");
    }

    @Test
    void noAddressIsNoAccount() {
        assertThat(AddressSecrets.hasAccount(null)).isFalse();
        assertThat(AddressSecrets.withoutAccount(null)).isNull();
        assertThat(AddressSecrets.withoutSecrets(null)).isNull();
    }
}
