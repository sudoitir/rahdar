/**
 * Notices of a search, in words (design 2.11). A cluster's answer carries stable codes with the sentence the server
 * wrote for them, naming the node, queue or limit it is about. The sentence is shown as it came; this module owns
 * what is true of each code when the server sent none, and what to say about a code this version does not know.
 * The raw object is never shown.
 */
export interface SearchNotice {
  code: string;
  message: string;
}

/** What a code says on its own, without the names the server fills in. */
const FIXED: Record<string, string> = {
  BODY_TRUNCATED:
    "Bodies longer than the broker's management-message-attribute-size-limit were cut, so a body condition may have missed messages.",
  BROWSE_WINDOW:
    'A queue holds more than the broker returns to a browse (maxBrowsePageSize). Turn on capture to search all of it.',
  NOT_BROWSABLE: 'RabbitMQ can read only streams without taking messages. Use a stream, or turn on capture.',
  DEFAULT_EXCHANGE: 'Messages published to the default exchange straight to a queue are not captured.',
  TIME_SECOND: 'The stream was read from the whole second before the start time.',
  SCAN_LARGE_TOPIC: 'A topic has more records in the window than the scan cap; narrow the time window.',
  NO_SUBSCRIPTION_MATCHED: 'No subscription on this cluster matches the name in FROM.',
  TARGET_CAPPED: 'The name matched more subscriptions than one search reads, so only some of them were searched.',
  EXCLUDED_BY_PERMISSION: 'A subscription matched the name, but you cannot read it, so it was not searched.',
  CLOCK_OFFSET_UNKNOWN: "A relative time window could not be adjusted for a node's clock.",
  INDEX_COVERAGE_GAP: 'The index cannot answer for part of the time window or the subscriptions asked for.',
  INDEX_ONLY_COLUMN: 'The query uses a column that only the index has, so the live broker cannot answer it.',
  CHANNEL_CHANGED: "A node's read changed channel during the search, so the rows are not all read the same way.",
  DESTINATION_SCOPED_CAPTURE:
    'Captured rows are what the destination routed; which queue received them is not recorded.',
  CAPTURE_NODE_GAP:
    'Capture is not running on every node this search read, so some nodes are complete and some sampled.',
  LOG_COLUMN_ABSENT:
    "This cluster's messages lack a key, partition or offset the query names, so it is NULL here. A condition that needs one cannot match, so those queues were not read; IS NULL keeps the row.",
  MASKED_AT_REST: 'The query compares a field the index stores masked, so it cannot find an original value.',
};

/** The line that tells an operator what the notice means. */
export function noticeLine(notice: SearchNotice): string {
  const fixed = FIXED[notice.code];
  if (fixed === undefined) return `A notice this version does not describe: ${notice.code}.`;
  return notice.message.trim() === '' ? fixed : notice.message;
}
