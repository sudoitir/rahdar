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
};

/** The line that tells an operator what the notice means. */
export function noticeLine(notice: SearchNotice): string {
  const fixed = FIXED[notice.code];
  if (fixed === undefined) return `A notice this version does not describe: ${notice.code}.`;
  return notice.message.trim() === '' ? fixed : notice.message;
}
