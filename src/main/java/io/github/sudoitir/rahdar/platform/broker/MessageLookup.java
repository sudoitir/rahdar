package io.github.sudoitir.rahdar.platform.broker;

/**
 * How a system whose selectors name a message by its id selects that one message. A system without this extension gives
 * a message a position no selector can name, so the message is looked for on the page it was listed on.
 */
public interface MessageLookup extends SystemExtension {

    /** The selector, in the system's own dialect, that only the message at this position matches. */
    String selectorOf(String position);
}
