package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;

/**
 * A stored notification channel, as the approval gate holds it.
 *
 * @param config the stored JSON; its addresses can carry a token, so the gate shows it redacted
 * @param sealedAs names the stored secret without saying anything about it; it changes when the secret is replaced, not
 *     when a key rotation wraps it again
 */
record NotificationChannelFacts(String name, String kind, String config, boolean enabled, String sealedAs) {

    static NotificationChannelFacts of(NotificationChannelEntity channel) {
        return new NotificationChannelFacts(
                channel.getName(),
                channel.getKind(),
                channel.getConfig(),
                channel.isEnabled(),
                channel.getSealed() == null ? null : SecretVault.fingerprint(channel.getSealed()));
    }

    /** The addresses in the configuration are never printed. */
    @Override
    public String toString() {
        return "NotificationChannelFacts[name=" + name + ", kind=" + kind + ", enabled=" + enabled + "]";
    }
}
