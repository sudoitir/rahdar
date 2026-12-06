package io.github.sudoitir.rahdar.feature.messages;

/** A dead-letter mapping that names a topic that is not there or is not a log; the field says which (400). */
public class DeadLetterMappingException extends RuntimeException {

    private final String code;
    private final String field;

    public DeadLetterMappingException(String code, String field, String message) {
        super(message);
        this.code = code;
        this.field = field;
    }

    public String code() {
        return code;
    }

    public String field() {
        return field;
    }
}
