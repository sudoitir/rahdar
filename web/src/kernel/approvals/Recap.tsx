import { Text } from '@mantine/core';

import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import type { HeldDisplayRow, HeldOperationDetail } from './api.ts';
import { changeText, targetText } from './columns.tsx';
import { requestText } from './requestText.ts';
import classes from './Approvals.module.css';

/** How many change rows the recap repeats before it points back to the page for the rest. */
const RECAP_ROWS = 5;

const rowText = (row: HeldDisplayRow) => (row.from == null ? targetText(row) : changeText(row));

/**
 * What is being decided, said once more where the decision is confirmed or a request cancelled: the summary,
 * what it does, the first changes and the reason, so the operator confirms what they just read.
 */
export function Recap({ detail, reason }: Readonly<{ detail: HeldOperationDetail; reason?: string | null }>) {
  const { lead, more, rows, reach } = requestText(detail);
  const items: DescriptionItem[] = rows.slice(0, RECAP_ROWS).map((row) => ({ term: row.label, value: rowText(row) }));
  if (reach) items.push({ term: 'Affects', value: reach });
  if (!detail.effect) items.push({ term: 'Affects', value: 'Not known: it could not be estimated' });
  if (reason !== undefined) items.push({ term: 'Your reason', value: reason || 'None given' });
  return (
    <div className={classes.recap}>
      <Text size="sm" fw="strong" mb="xs">
        {detail.operation.summary}
      </Text>
      {lead ? (
        <Text size="sm" mb="xs">
          {lead} {more}
        </Text>
      ) : null}
      {items.length > 0 ? <DescriptionList items={items} label="The request" /> : null}
      {rows.length > RECAP_ROWS ? (
        <Text size="xs" c="dimmed" mt="xs">
          And {rows.length - RECAP_ROWS} more changes, listed on the page.
        </Text>
      ) : null}
    </div>
  );
}
