package io.github.sudoitir.rahdar.platform.mcp.script;

/** A call that the script sees fail. The message is for its author and reaches the model, so it names no internals. */
public class ScriptCallException extends RuntimeException {

    public ScriptCallException(String message) {
        super(message);
    }
}
