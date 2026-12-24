package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** A creation or change the installation's creation rules do not allow, with every reason and the field it is about. */
public class CreationRefusedException extends ConflictException {

    /** One rule that is not met; {@code field} is the request's field, such as {@code partitions}. */
    public record Violation(String field, String message) {}

    private final transient List<Violation> violations;

    public CreationRefusedException(List<Violation> violations) {
        super(
                ClustersProblems.CREATION_RULE,
                violations.stream().map(Violation::message).collect(Collectors.joining(" ")));
        this.violations = new ArrayList<>(violations);
    }

    public List<Violation> violations() {
        return Collections.unmodifiableList(violations);
    }
}
