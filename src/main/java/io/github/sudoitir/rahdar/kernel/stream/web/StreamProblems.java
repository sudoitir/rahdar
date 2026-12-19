package io.github.sudoitir.rahdar.kernel.stream.web;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the event streams (ADR-0260). */
public final class StreamProblems {

    public static final ProblemType STREAM_TOPICS_UNKNOWN = ProblemType.define(
            "stream-topics-unknown",
            "No topic this stream can carry",
            "The estate stream carries only the topics that active plugins declare, and none of the topics asked for is one. The detail lists what was asked. Ask for a topic your plugin declares, or open a cluster's own stream for the built-in topics.",
            BAD_REQUEST);

    private StreamProblems() {}
}
