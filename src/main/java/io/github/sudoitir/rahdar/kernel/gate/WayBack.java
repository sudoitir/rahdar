package io.github.sudoitir.rahdar.kernel.gate;

/**
 * Where a running operation says how to put back what it changed: another operation, asked for by its type
 * ({@link PublishedOperation}), with the state from before as its input. It is only offered. Putting something back is a
 * change like any other: previewed, authorised for whoever asks, and held where a policy says so.
 */
public interface WayBack {

    /**
     * Offers {@code input} as the way back from the operation now running on this thread. Outside an operation of
     * {@code type}, such as in one that is part of a bulk run, it does nothing: a part's way back is not the whole's.
     * It never throws, because the change itself is done.
     *
     * @param type the type of the operation that is running and offers this
     * @param input what the reversing operation takes, or {@code null} when nothing can be put back
     * @param note what is not put back, as a sentence, or {@code null}
     */
    void offer(String type, Record input, String note);
}
