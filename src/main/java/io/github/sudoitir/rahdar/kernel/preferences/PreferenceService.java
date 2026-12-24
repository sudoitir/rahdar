package io.github.sudoitir.rahdar.kernel.preferences;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The preferences of one account. They decide nothing but how the console looks, so a change is not audited. */
@Service
@RequiredArgsConstructor
public class PreferenceService {

    /** Several times the tables the console has. */
    static final int MAX_KEYS = 500;

    static final int MAX_VALUE = 8_000;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,199}");

    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public Map<String, String> of(UUID userId) {
        Map<String, String> values = new TreeMap<>();
        jdbc.sql("SELECT key, value FROM user_preference WHERE user_id = :user")
                .param("user", userId)
                .query(row -> {
                    values.put(row.getString("key"), row.getString("value"));
                });
        return values;
    }

    /** Sets the given preferences and leaves the others. Two browsers that set the same one: the later stands. */
    @Transactional
    public void put(UUID userId, Map<String, String> changes) {
        changes.forEach(PreferenceService::check);
        // In key order, so two requests of one account take their row locks in the same order.
        new TreeMap<>(changes)
                .forEach((key, value) -> jdbc.sql("""
                        INSERT INTO user_preference (updated_at, key, value, user_id)
                        VALUES (now(), :key, :value, :user)
                        ON CONFLICT (user_id, key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at
                        """)
                        .param("key", key)
                        .param("value", value)
                        .param("user", userId)
                        .update());
        long kept = jdbc.sql("SELECT count(*) FROM user_preference WHERE user_id = :user")
                .param("user", userId)
                .query(Long.class)
                .single();
        if (kept > MAX_KEYS) {
            throw new IllegalArgumentException("An account keeps up to " + MAX_KEYS + " preferences.");
        }
    }

    private static void check(String key, String value) {
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(
                    "A preference's key is 1 to 200 letters, digits, dots, colons, dashes and underscores.");
        }
        if (value == null || value.length() > MAX_VALUE || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException(
                    "A preference's value is text of up to " + MAX_VALUE + " characters, none of them NUL.");
        }
    }
}
