package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What Connect says about settings that somebody sent, without an answer to a guess. A hidden value alone would be masked in
 * what Connect quotes, so a list of guesses would come back with the right one marked. So no value is quoted, and words
 * that repeat one in another way are not shown at all, whether it is the hidden one or not.
 *
 * @param hidden the stored values that no text may carry
 * @param sent the values that a change to a connector sends; none for a new one, which holds nothing to guess
 */
record ConnectWords(List<String> hidden, List<String> sent) {

    static final String NOT_SHOWN = "its words repeat a value, so they are not shown.";

    /** How the driver marks what it hid. */
    private static final String DRIVER_MASK = "****";

    /** Kafka's own wording. A value may hold anything, a line break and these very words too, so the last ones count. */
    private static final Pattern QUOTED =
            Pattern.compile("Invalid value\\b.*\\bfor configuration [^\\s:]+", Pattern.DOTALL);

    private static final Pattern BETWEEN_VALUES = Pattern.compile("[,;\\s]+");
    private static final Pattern BETWEEN_WORDS = Pattern.compile("[^\\p{L}\\p{N}_]+");

    ConnectWords {
        hidden = List.copyOf(hidden);
        sent = sent.stream().filter(Objects::nonNull).toList();
    }

    /** What is wrong with one setting. */
    String about(String key, String said) {
        return shown(said, "Invalid value for configuration " + key, "Connect refused it: " + NOT_SHOWN);
    }

    /** A failure of the whole change, which does not say which setting it is about but in its words. */
    BrokerException in(BrokerException e) {
        return KafkaConnectors.saying(e, shown(e.getMessage(), "Invalid value for a setting", NOT_SHOWN));
    }

    private String shown(String said, String unquoted, String instead) {
        if (said == null) {
            return null;
        }
        String left = QUOTED.matcher(said).replaceFirst(Matcher.quoteReplacement(unquoted));
        String clean = SecretRedactor.redact(KafkaConnectors.without(left, hidden));
        return clean.contains(SecretRedactor.MASK) || clean.contains(DRIVER_MASK) || repeatsWhatWasSent(left)
                ? instead
                : clean;
    }

    private boolean repeatsWhatWasSent(String text) {
        String words = text.toLowerCase(Locale.ROOT);
        return sent.stream()
                .map(value -> value.toLowerCase(Locale.ROOT))
                .flatMap(value -> Stream.of(
                                Stream.of(value.strip()),
                                BETWEEN_VALUES.splitAsStream(value),
                                BETWEEN_WORDS.splitAsStream(value))
                        .flatMap(parts -> parts))
                // One character is no secret, and "at least 1" does not repeat it.
                .filter(part -> part.length() > 1)
                .distinct()
                .anyMatch(part -> repeats(words, part));
    }

    /** By the rule that {@link KafkaConnectors#without} masks by: a short value only where it is a word of its own. */
    private static boolean repeats(String words, String part) {
        return part.length() >= 4
                ? words.contains(part)
                : Pattern.compile("(?<!\\w)" + Pattern.quote(part) + "(?!\\w)")
                        .matcher(words)
                        .find();
    }
}
