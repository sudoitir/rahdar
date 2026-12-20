import { Group, Text } from '@mantine/core';

import { RedactionMarks } from '../../ui/RedactedValue.tsx';
import { redactionsAt } from '../../ui/redactions.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { SearchRow } from './api.ts';
import { searchSourceWord, sourceOf } from './resultColumns.ts';
import { SYSTEM_WORD } from './scopeLabels.ts';

/** The cluster a message came from, with its system in a dimmed word so two clusters with alike names stay apart. */
export function ClusterCell({ row }: Readonly<{ row: SearchRow }>) {
  return (
    <Group gap="xs" wrap="nowrap" style={{ minInlineSize: 0, blockSize: 'var(--as-row-h)' }}>
      <Text size="xs" truncate style={{ minInlineSize: 0 }}>
        {row.clusterName}
      </Text>
      <Text size="xs" c="dimmed" span style={{ flexShrink: 0, whiteSpace: 'nowrap' }}>
        {SYSTEM_WORD[row.system]}
      </Text>
    </Group>
  );
}

/**
 * Live, Index or Sample, with what that claims on hover. Live is the usual answer, so it is a quiet word; a copy from the
 * index or a sample is the one to notice, so it alone carries the badge's outline.
 */
export function SearchSourceBadge({ row }: Readonly<{ row: SearchRow }>) {
  const word = searchSourceWord(row);
  return (
    <span title={sourceOf(row).claim}>
      {word === 'Live' ? (
        <Text size="xs" c="dimmed" span>
          {word}
        </Text>
      ) : (
        <StatusBadge>{word}</StatusBadge>
      )}
    </span>
  );
}

/**
 * The first line of the body, and that the rest was cut, withheld or masked: a preview that looks complete misleads.
 * A body that could not be decoded says so in place of text.
 */
export function SummaryCell({ row, text }: Readonly<{ row: SearchRow; text: string }>) {
  const withheld = row.withheld ?? [];
  return (
    <Group gap="xs" wrap="nowrap" style={{ blockSize: 'var(--as-row-h)' }}>
      <Text size="xs" truncate style={{ flex: '1 1 auto', minInlineSize: '10ch' }}>
        {text || (
          <Text span c="dimmed">
            (empty)
          </Text>
        )}
      </Text>
      {row.bodyTruncated ? (
        // The word is the mark: it keeps its letters, and the preview text gives way to it.
        <span title="Cut by the management channel" style={{ flex: 'none' }}>
          <StatusBadge tone="warning">truncated</StatusBadge>
        </span>
      ) : null}
      {withheld.length > 0 ? (
        <span title={withheld.map((w) => w.reason).join(' ')}>
          <StatusBadge>withheld</StatusBadge>
        </span>
      ) : null}
      <RedactionMarks redactions={redactionsAt(row.redactions ?? [], 'BODY')} />
    </Group>
  );
}
