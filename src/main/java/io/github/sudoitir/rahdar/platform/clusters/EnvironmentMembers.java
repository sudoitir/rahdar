package io.github.sudoitir.rahdar.platform.clusters;

import java.util.List;
import java.util.UUID;

/** Clusters that are kept elsewhere and can be in an environment too. */
public interface EnvironmentMembers {

    record Member(UUID id, String name) {}

    List<Member> in(UUID environmentId);
}
