package io.github.sudoitir.rahdar.feature.flow;

import java.util.regex.Pattern;

/**
 * The application behind a client, as far as the broker tells. A client id is often made anew for each connection, so
 * the parts that change are taken off: otherwise one application would be a new one after every restart.
 * Whoever connects chooses the id, so no pattern here may need more than one pass over it.
 *
 * @param name empty when the client gave nothing to name it by
 * @param by what the name was taken from
 */
record ApplicationName(String name, By by) {

    enum By {
        CLIENT_ID,
        USER,
        HOST,
        NOTHING
    }

    private static final Pattern UUID_PART =
            Pattern.compile("(?i)[-_.:]?[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** Spring AMQP's {@code rabbitConnectionFactory#6c2ed0cd:0}: an identity hash and a counter. */
    private static final Pattern COUNTED = Pattern.compile("#[0-9a-f]{1,8}(:\\d+)?$");

    /** What is left of an id that was all made up, such as {@code ID:} or {@code ID::1}. */
    private static final Pattern NOTHING_LEFT = Pattern.compile("(?i)(ID)?[-_.:\\d]*");

    /** Longer than any name a person gives; the rest is cut. */
    private static final int LONGEST = 200;

    /** RabbitMQ's name for a connection that has none: {@code 10.0.0.5:51234 -> 10.0.0.9:5672}. */
    private static final Pattern ADDRESS_PAIR = Pattern.compile(":\\d{1,5} -> ");
    /** What the JMS client makes up: {@code ID:host-51234-1700000000000-0:1}. */
    private static final Pattern MADE_UP_ID = Pattern.compile("-\\d{1,5}-\\d{10}");

    static ApplicationName of(String clientId, String user, String host) {
        String id = clientId == null ? "" : clientId.trim();
        if (ADDRESS_PAIR.matcher(id).find()
                || id.startsWith("ID:") && MADE_UP_ID.matcher(id).find()) {
            id = "";
        }
        id = COUNTED.matcher(UUID_PART.matcher(id).replaceAll(""))
                .replaceAll("")
                .trim();
        if (!NOTHING_LEFT.matcher(id).matches()) {
            return new ApplicationName(cut(id), By.CLIENT_ID);
        }
        if (user != null && !user.isBlank()) {
            return new ApplicationName(cut(user.trim()), By.USER);
        }
        if (host != null && !host.isBlank()) {
            return new ApplicationName(cut(host.trim()), By.HOST);
        }
        return new ApplicationName("", By.NOTHING);
    }

    private static String cut(String name) {
        return name.length() > LONGEST ? name.substring(0, LONGEST) : name;
    }
}
