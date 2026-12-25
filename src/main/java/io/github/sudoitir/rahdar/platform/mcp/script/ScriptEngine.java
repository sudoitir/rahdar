package io.github.sudoitir.rahdar.platform.mcp.script;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Runs one script an agent wrote, with nothing in reach but the {@link Host}. The script's own thread carries no identity
 * and never touches a database or a broker: every call it makes is answered on the thread that called {@link #run}, which
 * has the caller's permissions and audit parent. Stopping a script therefore never interrupts a read half-way.
 */
public interface ScriptEngine {

    /**
     * What a script may reach, called on the thread that runs the script for its caller.
     */
    @FunctionalInterface
    interface Host {
        /**
         * Answers one call.
         *
         * @param function the function's name, as the script's prelude names it; anything may arrive here
         * @param arguments a JSON array
         * @return JSON
         * @throws ScriptCallException when the script should see the call fail, with a message for its author
         */
        String call(String function, String arguments);
    }

    /** What one run may use. */
    record Limits(Duration time, int memoryMegabytes, int calls, int outputCharacters) {}

    /**
     * How a run ended.
     *
     * @param value the JSON of what the script returned; null unless it completed
     * @param problem why it did not complete, for the script's author; null when it did
     * @param log what the script printed, cut to a length
     */
    record Result(
            Ending ending, @Nullable String value, @Nullable String problem, String log, int calls) {}

    enum Ending {
        COMPLETED,
        /** The script threw, does not parse, or returned what cannot be passed on. */
        FAILED,
        /** It used up a limit. */
        LIMIT,
        /** It was told to stop and has not: its thread and memory are still in use. */
        RUNAWAY
    }

    /**
     * @param prelude code of ours that runs first and defines what the script calls, as properties of {@code globalThis}
     * @param script the body of an async function, so it may {@code return} and {@code await}
     */
    Result run(String prelude, String script, Host host, Limits limits);

    /** How many scripts were told to stop and still run. */
    int runaways();
}
