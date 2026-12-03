package io.github.sudoitir.rahdar.platform.broker;

/**
 * A record to produce that does not fit: a value that is not valid in its encoding, a schema it does not match, a
 * partition out of range, a header name that is not allowed. It names the field and never repeats the content.
 */
public class InvalidRecordException extends RuntimeException {

    private final String field;

    public InvalidRecordException(String field, String message) {
        super(message);
        this.field = field;
    }

    /** The part of the record that does not fit: key, value, partition or headers[n].name. */
    public String field() {
        return field;
    }
}
