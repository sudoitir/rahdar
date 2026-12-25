package io.github.sudoitir.rahdar.feature.sets;

import java.util.Set;

/**
 * One entry of a set.
 *
 * @param cleared the fields written as null, which take away what is there; a field left out is left alone
 */
public record Declared<E extends Record>(E entry, Set<String> cleared) {}
