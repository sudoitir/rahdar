import { Text, VisuallyHidden } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import linkClasses from '../../ui/InlineLink.module.css';
import { MiddleTruncate } from '../../ui/table/index.ts';
import type { MessageSummaryView } from './api.ts';

/**
 * The body's preview, and that it is cut short: a preview that looks complete misleads. The cut is an ellipsis at the
 * end of the text (the column's header says so once), not a badge on every row of a queue whose bodies are all long.
 */
export function BodyPreview({ message: m }: Readonly<{ message: MessageSummaryView }>) {
  if (m.tombstone) {
    return (
      <Text size="xs" c="dimmed">
        Tombstone (no value)
      </Text>
    );
  }
  return (
    // Positioned, so the visually hidden note is laid out inside the cell and cannot widen the table past a long body.
    <Text size="xs" truncate pos="relative">
      {m.bodyPreview == null ? (
        <Text span c="dimmed">
          (empty)
        </Text>
      ) : (
        <span>{m.bodyPreview}</span>
      )}
      {m.bodyTruncated ? (
        <>
          <span aria-hidden>…</span>
          <VisuallyHidden component="span"> (cut short)</VisuallyHidden>
        </>
      ) : null}
    </Text>
  );
}

/** A record written without a key: dimmed words, so a blank is never read as a value that did not load. */
export function NoKey() {
  return (
    <Text span size="xs" c="dimmed">
      no key
    </Text>
  );
}

/** A dead-letter subscription's name, shortened in the middle so its distinguishing end stays in view, as a link to its messages. */
export function SubscriptionLink({
  clusterId,
  subscriptionName,
}: Readonly<{ clusterId: string; subscriptionName: string }>) {
  return (
    <Link
      to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(subscriptionName)}/messages`}
      className={linkClasses.link}
    >
      <MiddleTruncate text={subscriptionName} />
    </Link>
  );
}
