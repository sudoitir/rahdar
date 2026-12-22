package io.github.sudoitir.rahdar.kernel.gate;

import jakarta.validation.Validator;
import java.util.stream.Collectors;

/**
 * Applies the rules an endpoint's request is checked by to one built from the input of a {@link PublishedOperation},
 * which reaches the feature without passing that endpoint.
 */
public final class InputRules {

    private InputRules() {}

    /** The request, or a refusal that names each field and what it must be, never its value. */
    public static <T> T checked(Validator validator, T request) {
        String problems = validator.validate(request).stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .sorted()
                .collect(Collectors.joining("; "));
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(problems);
        }
        return request;
    }
}
