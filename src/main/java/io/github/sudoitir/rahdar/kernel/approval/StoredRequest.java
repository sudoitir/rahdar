package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import java.util.List;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the database keeps of a request, as others may read it. It is cleaned before it is stored; an earlier release
 * may have stored a credential in it, so every reader of the table reads it through here.
 */
final class StoredRequest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<DisplayRow>> DISPLAY = new TypeReference<>() {};

    /** The change whose rows are named after settings, so that a name says that the value is a secret. */
    private static final String CONNECTOR_CHANGE = "kafka.connector.change";

    static String text(String stored) {
        return SecretRedactor.redact(stored);
    }

    static List<DisplayRow> rows(String type, String display) {
        return JSON.readValue(display, DISPLAY).stream()
                .map(row -> CONNECTOR_CHANGE.equals(type) && SecretRedactor.isCredentialKey(row.label())
                        ? ChangedRows.said(row, StoredRequest::masked)
                        : GateEngine.readable(row))
                .toList();
    }

    /** Words that stand for a value stay: they say more than the mask. */
    private static String masked(String value) {
        return ChangedRows.NOT_SHOWN.equals(value) || ChangedRows.SECRET.equals(value) ? value : SecretRedactor.MASK;
    }

    private StoredRequest() {}
}
