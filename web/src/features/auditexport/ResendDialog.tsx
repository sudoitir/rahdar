import { useState } from 'react';
import { Stack, Text } from '@mantine/core';
import { DateTimePicker } from '@mantine/dates';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { displayZone, instantOfWallClock, useDisplayZone, wallClockOf } from '../../kernel/time/timezone.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import type { ActionVerb } from '../../ui/notify.ts';
import { More, outcome } from './destinationDialogs.tsx';
import { entries } from './destinations.ts';
import {
  useNeedsSecond,
  useResend,
  useResendPreview,
  type Destination,
  type ResendPreview,
} from './destinationsApi.ts';

const SEND: ActionVerb = { verb: 'Send', past: 'Sending', progressive: 'Sending' };

/** How many entries go there again, from when, and whether that is all there was. */
function Counted({ preview: { entries: count, firstEntry, firstAt, complete } }: Readonly<{ preview: ResendPreview }>) {
  return (
    <>
      <Text size="sm" fw="medium">
        {entries(count)}. The first is {firstEntry}, written {absoluteLabel(firstAt)}.
      </Text>
      {complete ? null : <Text size="sm">There may have been more: nothing older is kept to send.</Text>}
    </>
  );
}

/** Sends again what was written from a time on. The time is asked for, and how much that is shows before the button works. */
export function ResendDialog({ destination, onClose }: Readonly<{ destination: Destination; onClose: () => void }>) {
  useDisplayZone();
  const { id, name, enabled } = destination;
  const [from, setFrom] = useState<string>();
  const preview = useResendPreview(id, from);
  const resend = useResend(id);
  const second = useNeedsSecond();
  const counted = preview.data;
  const nothing = problemSlug(preview.error) === 'audit-destination-nothing-to-resend';

  let said = <Text size="sm">Choose a time to see how many entries that is.</Text>;
  if (nothing) {
    said = <Text size="sm">It has received nothing that was written from then on. Choose an earlier time.</Text>;
  } else if (preview.error) {
    said = <ErrorState variant="inline" error={preview.error} onRetry={() => void preview.refetch()} />;
  } else if (counted) said = <Counted preview={counted} />;
  else if (from) said = <Text size="sm">Counting the entries…</Text>;

  const what = counted ? `${entries(counted.entries)} again` : 'again';
  return (
    <ConfirmDialog
      opened
      onClose={onClose}
      align="top"
      hold
      title={`Send records to ${name} again?`}
      confirmLabel={`${second ? 'Ask to send' : 'Send'} ${what}`}
      pending={resend.isPending}
      disarmed={!counted}
      consequence={
        <Stack gap="md">
          <DateTimePicker
            label={`Written from (${displayZone()})`}
            placeholder="DD MMM YYYY HH:mm:ss"
            valueFormat="DD MMM YYYY HH:mm:ss"
            withSeconds
            submitButtonProps={{ 'aria-label': 'Use this time' }}
            timePickerProps={{ hoursInputLabel: 'Hours', minutesInputLabel: 'Minutes', secondsInputLabel: 'Seconds' }}
            value={from ? wallClockOf(new Date(from)) : null}
            onChange={(next) => {
              resend.reset();
              setFrom(next ? instantOfWallClock(next)?.toISOString() : undefined);
            }}
          />
          <Stack gap="xs" aria-live="polite">
            {said}
          </Stack>
          {nothing ? null : (
            <Text size="sm">
              New records wait until these have arrived. A receiver that does not compare number and hash then has them
              twice.
              {enabled ? '' : ' It is paused, so nothing is sent until you resume it.'}
            </Text>
          )}
          <More second={second} error={resend.error} />
        </Stack>
      }
      onConfirm={() => {
        if (from) resend.mutate(from, outcome(SEND, `${what.replace(/ again$/, '')} to ${name} again`, onClose));
      }}
    />
  );
}
