package io.github.sudoitir.rahdar.feature.sets;

import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Where the entries of one kind are planned.
 *
 * @param clusterId null for a kind that is on no cluster
 * @param declares whether the set declares an entry of this section with this name, on no cluster
 */
public record SetPlace(UUID clusterId, BiPredicate<String, String> declares) {}
