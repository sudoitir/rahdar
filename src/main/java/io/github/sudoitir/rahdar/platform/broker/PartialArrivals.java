package io.github.sudoitir.rahdar.platform.broker;

/**
 * A system whose count of a queue's arrivals leaves some out, such as the messages a dead-letter exchange brings. More can
 * then be waiting than the count explains, and the count says nothing of how long those wait. A system without this
 * counts every arrival.
 */
public interface PartialArrivals extends SystemExtension {}
