package io.github.sudoitir.rahdar.feature.auditexport;

/** The number and hash of an entry, as somebody kept them outside Rahdar. */
public record ChainHead(long seq, String hash) {}
