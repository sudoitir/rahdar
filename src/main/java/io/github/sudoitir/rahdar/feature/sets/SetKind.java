package io.github.sudoitir.rahdar.feature.sets;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * One kind of thing a set can declare. A bean of this type is all that a new kind needs: it is a section of the
 * document, and its entries are read, checked and planned through it.
 *
 * @param <E> an entry: a record of text, numbers, booleans, enums, lists of text, maps of text to text or numbers, and
 *     such records, with Bean Validation rules on what it must have. The engine reads the entry's cluster itself
 */
public interface SetKind<E extends Record> {

    /** The document's section, such as {@code topics}. */
    String section();

    /** One entry in a sentence, such as {@code topic}. */
    String noun();

    /** The section's place in a plan: what others refer to comes first. */
    int order();

    Class<E> entryType();

    /** The broker system whose clusters have it, which its state is read from; empty when Rahdar keeps it. */
    default Optional<String> system() {
        return Optional.empty();
    }

    /** Whether each entry names a cluster. */
    default boolean onCluster() {
        return true;
    }

    /** The fields that may be written as null, which takes away what is there. */
    default Set<String> clearable() {
        return Set.of();
    }

    /** The fields that say where a secret is. What else is written in one may be the secret, so it is not repeated. */
    default Set<String> secrets() {
        return Set.of();
    }

    /** The most entries of the kind in a set; the limit of the whole set holds as well. */
    default int most() {
        return Integer.MAX_VALUE;
    }

    /** The most entries of a cluster that are planned in one call. What was planned before a cluster went silent is kept. */
    default int together() {
        return Integer.MAX_VALUE;
    }

    /** What the fields' own rules cannot say. */
    default void check(E entry, Mistakes mistakes) {}

    /** What tells the entry from the others on its cluster. It is asked only of an entry without a mistake. */
    String name(E entry);

    /**
     * What applying each entry would do, in their order. Nothing is changed. It is run as the caller and says what they
     * may not do or know in the answer: it uses the quiet checks, as a refusal for each entry would fill the audit trail.
     * What is thrown makes every entry unknown. A permission the caller lacks to make a change is told beside it, and
     * hides neither the change nor what stands in its way.
     */
    List<Planned> plan(SetPlace place, List<Declared<E>> entries);

    /** Told what is wrong with an entry. */
    interface Mistakes {
        /** @param message what is wrong and what to do, without the value */
        void add(String field, String message);
    }
}
