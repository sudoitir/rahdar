package io.github.sudoitir.rahdar.feature.sets;

/**
 * One mistake in a document. The message may repeat the name of a cluster, an entry or a field, and no other value: that
 * may be a secret in the wrong place. Under a field that says where a secret is, it does not repeat names either.
 *
 * @param document {@code set} or {@code values}
 * @param line counted from 1; null when it is about the whole document
 * @param entry what it is about, such as {@code topic orders.created}; null when it is about no entry
 * @param field null when it is about no single field
 */
public record SetProblem(String document, Integer line, String entry, String field, String message) {

    public static final String SET = "set";
    public static final String VALUES = "values";
}
