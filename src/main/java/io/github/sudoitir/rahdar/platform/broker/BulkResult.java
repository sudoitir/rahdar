package io.github.sudoitir.rahdar.platform.broker;

import java.util.List;

/**
 * What an operation on a list of message ids did. When it stopped part-way, {@code error} says why
 * and {@code notDone} holds every id that was not acted on — the ones the broker refused and every
 * id after the batch that failed — so a caller never reports "failed" for an operation that already
 * acted on some messages.
 *
 * @param unconfirmed the ids that were sent and that the broker did not confirm: each may have been acted on, so they
 *     are in neither of the other two
 */
public record BulkResult(long affected, List<String> notDone, List<String> unconfirmed, String error) {

    public BulkResult {
        notDone = List.copyOf(notDone);
        unconfirmed = List.copyOf(unconfirmed);
    }

    public BulkResult(long affected, List<String> notDone, String error) {
        this(affected, notDone, List.of(), error);
    }

    public boolean partial() {
        return error != null;
    }
}
