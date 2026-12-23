package io.github.sudoitir.rahdar.kernel.settings;

import java.time.Duration;

/**
 * Says which change of a setting would take away what proves how the installation was used, such as a shorter retention of
 * it. {@code settings.apply} then carries {@code GATE_INTEGRITY}, so a second person is asked as soon as there is any
 * approval policy. A module contributes it as a bean for the settings of its own.
 */
public interface EvidenceSetting {

    /**
     * @param from the value now
     * @param to the value it would have, already checked
     */
    boolean weakens(String key, String from, String to);

    /** Whether the retention {@code to} keeps less than {@code from}. Both are as they are written in a setting. */
    static boolean isShorter(String from, String to) {
        return !forever(to) && (forever(from) || duration(to).compareTo(duration(from)) < 0);
    }

    private static boolean forever(String value) {
        return SettingDef.FOREVER.equalsIgnoreCase(value.trim());
    }

    private static Duration duration(String value) {
        return Duration.parse(SettingsService.toIso(value));
    }
}
