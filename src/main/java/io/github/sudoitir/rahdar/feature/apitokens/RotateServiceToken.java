package io.github.sudoitir.rahdar.feature.apitokens;

import java.util.UUID;

/** The parameters of the gated {@code token.rotate-service} operation: a new secret for a service account's token. */
public record RotateServiceToken(UUID accountId, UUID tokenId) {}
