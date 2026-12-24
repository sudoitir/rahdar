package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AuditDestinationSettingsTest {

    static AuditDestinationSettings syslog(String host, int port) {
        return new AuditDestinationSettings(host, port, null, null, null, null, null, null, null, null);
    }

    static AuditDestinationSettings at(String url) {
        return new AuditDestinationSettings(null, null, null, null, null, url, null, null, null, null);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://siem.example/hook",
                "https://alice:token-1@siem.example/",
                "https://siem.example/#token-1",
                "https:///token-1",
                "https://[fe80::1%25eth0]/token-1",
                "https://siem.example:70000/token-1",
                "https://siem.example/token-1 x"
            })
    void anAddressThatIsNotUsedIsRefusedWithoutBeingRepeated(String url) {
        assertThatThrownBy(() -> at(url).requireValid(AuditDestinationKind.WEBHOOK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings.url: ")
                .hasMessageNotContaining("token-1");
    }

    @Test
    void aSettingOfAnotherKindIsRefused() {
        assertThatThrownBy(() -> syslog("siem.example", 6514).requireValid(AuditDestinationKind.WEBHOOK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings.host: ");
        assertThatCode(() -> syslog("siem.example", 6514).requireValid(AuditDestinationKind.SYSLOG))
                .doesNotThrowAnyException();
    }

    @Test
    void aSourceTypeIsForSplunkAlone() {
        AuditDestinationSettings named =
                at("https://siem.example/").withSourceType(AuditDestinationKind.SPLUNK_HEC, null);

        assertThat(named.sourceType()).isEqualTo("rahdar:audit");
        assertThatCode(() -> named.requireValid(AuditDestinationKind.SPLUNK_HEC))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> named.requireValid(AuditDestinationKind.WEBHOOK))
                .hasMessageStartingWith("settings.sourceType: ");
        assertThat(at("https://siem.example/")
                        .withSourceType(AuditDestinationKind.ELASTIC, null)
                        .sourceType())
                .isNull();
    }

    @Test
    void whatIsNoCertificateIsRefused() {
        AuditDestinationSettings settings = new AuditDestinationSettings(
                null, null, null, null, null, "https://siem.example/", null, null, null, "-----BEGIN nothing-----");

        assertThatThrownBy(() -> settings.requireValid(AuditDestinationKind.WEBHOOK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings.caPem: ");
    }

    @Test
    void anotherHostOrPortIsElsewhereAndAnotherPathIsNot() {
        AuditDestinationSettings before = at("https://siem.example/a");

        assertThat(at("https://SIEM.example:443/b?c=d").isElsewhere(before)).isFalse();
        assertThat(at("https://siem.example:8443/a").isElsewhere(before)).isTrue();
        assertThat(at("https://other.example/a").isElsewhere(before)).isTrue();
    }

    @Test
    void thePathIsTakenOutWithTheQueryAndPutBack() {
        AuditDestinationSettings asked = at("https://siem.example:8443/a%20b/c?d=%2F");

        assertThat(asked.path()).isEqualTo("/a%20b/c?d=%2F");
        assertThat(asked.withoutPath().url()).isEqualTo("https://siem.example:8443");
        assertThat(asked.withoutPath().path()).isNull();
        assertThat(asked.withoutPath().address(asked.path())).hasToString(asked.url());
        assertThat(at("https://siem.example/").path()).isEqualTo("/");
        assertThat(at("https://[fd12::1]/x").withoutPath().url()).isEqualTo("https://[fd12::1]");
    }

    @Test
    void whatIsShownHasNoPath() {
        AuditDestinationSettings settings = at("https://siem.example/token-1");

        assertThat(settings.shownAddress()).isEqualTo("siem.example:443");
        assertThat(settings.toString()).doesNotContain("token-1");
    }
}
