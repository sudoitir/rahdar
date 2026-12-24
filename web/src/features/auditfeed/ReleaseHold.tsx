import { useState } from 'react';
import { Stack, Text, Textarea } from '@mantine/core';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { absoluteLabel, timesInWords } from '../../kernel/time/time.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useFrees, useReleaseHold, useReleasePlan, type Hold, type ReleasePreview } from './api.ts';
import classes from './Holds.module.css';
import { keptFor, lossUnknown, records, sentence, shortReason, totals } from './holds.ts';
import { MonthBars } from './MonthBars.tsx';

const RELEASE: ActionVerb = { verb: 'Release', past: 'Released', progressive: 'Releasing' };

/** What releasing deletes and when, then what stays and why. The deletion comes first, also when there is none. */
function Reach({ preview, held }: Readonly<{ preview: ReleasePreview; held: boolean }>) {
  const { due, undelivered, later, kept } = totals(preview);
  const { atLeast, retention, purgeRefused } = preview;
  if (purgeRefused) {
    return (
      <Text size="sm">
        How many records would be deleted is not known. They may be deleted once the purge can run.{' '}
        {timesInWords(purgeRefused)}
      </Text>
    );
  }
  const limit = keptFor(retention);
  let next = retention.nextPurgeAt ? `by ${absoluteLabel(retention.nextPurgeAt)}` : 'at the next clean-up';
  if (held) next = 'at the first clean-up after approval';
  let loss = 'No record is deleted now.';
  // Until somebody approves, more records get old enough.
  if (due > 0) loss = `${sentence(records(due, atLeast || held))} ${due === 1 ? 'is' : 'are'} deleted ${next}.`;
  else if (lossUnknown(preview)) loss = `How many records are deleted ${next} is not known.`;
  else if (held && later > 0 && limit) loss = `No record is old enough yet. Some may be ${next}.`;
  return (
    <>
      <p className={classes.reach} data-loss={due > 0 || undefined}>
        {loss}
      </p>
      <ul className={classes.rest}>
        {undelivered > 0 ? (
          <li>
            {sentence(records(undelivered, atLeast))} {undelivered === 1 ? 'follows' : 'follow'} once every receiver has{' '}
            {undelivered === 1 ? 'it, or when it is' : 'them, or when they are'} too old to wait for.
          </li>
        ) : null}
        {later > 0 && limit ? (
          <li>
            {sentence(records(later, atLeast))} {later === 1 ? 'goes' : 'go'} on reaching {limit}.
          </li>
        ) : null}
        {later > 0 && !limit ? (
          <li>{sentence(records(later, atLeast))} stay: audit records are kept for ever.</li>
        ) : null}
        {kept > 0 ? <li>{sentence(records(kept, atLeast))} stay: another hold covers them.</li> : null}
        {atLeast && preview.months.length > 0 ? (
          <li>Not every record could be counted, so there may be more.</li>
        ) : null}
      </ul>
      <MonthBars
        label="Records of this hold by month"
        months={preview.months.map((month) => ({
          month: month.month,
          rows: month.due + month.undelivered + month.later + month.kept,
          lost: month.due,
        }))}
      />
    </>
  );
}

function confirmLabel(preview: ReleasePreview | undefined, failed: boolean, held: boolean): string {
  const ask = held ? 'Ask to release' : 'Release';
  if (failed || (preview && lossUnknown(preview))) return `${ask} an unknown number of records`;
  if (!preview) return `${ask} the hold`;
  const { due } = totals(preview);
  return due > 0 ? `${ask} and delete ${records(due, preview.atLeast || held)}` : `${ask} the hold`;
}

/**
 * Releases a hold, by holding: what its records were kept from then happens to them. The dialog says first which are
 * deleted and when. With an approval policy the release waits for a second person, which it says before anybody asks.
 */
export function ReleaseHold({ hold, opened, onClose }: Readonly<{ hold: Hold; opened: boolean; onClose: () => void }>) {
  const release = useReleaseHold(hold.id);
  const frees = useFrees(hold.id, opened);
  const plan = useReleasePlan(hold.id, opened);
  const [reason, setReason] = useState('');
  // A count from before says nothing about now: not while it is taken again, nor when that failed.
  const preview = frees.isFetching || frees.isError ? undefined : frees.data;
  const held = plan.data?.outcome === 'HOLD';
  const said = reason.trim() !== '';
  const subject = `the legal hold "${shortReason(hold.reason, 50)}"`;

  const close = () => {
    release.reset();
    setReason('');
    onClose();
  };
  const run = () =>
    release.mutate(reason.trim(), {
      onSuccess: () => {
        notify.succeeded({ action: RELEASE, subject });
        close();
      },
      onError: (error) => {
        if (!heldOf(error)) return;
        notify.settle(error, { action: RELEASE, subject, cause: error.message, next: '', onHeld: close });
      },
    });

  let blocked: string | undefined;
  if (problemSlug(plan.error) === 'legal-hold-released' || problemSlug(release.error) === 'legal-hold-released') {
    blocked = 'Somebody released this hold already. Close this to see who.';
  } else if (plan.data?.outcome === 'DENY') blocked = plan.data.reason ?? 'The release would be refused now.';
  else if (plan.isError) blocked = plan.error.message;

  const failed = release.error && !heldOf(release.error) && !blocked ? release.error : null;
  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      title="Release this legal hold?"
      tone="danger"
      size="lg"
      scroll="dialog"
      confirmLabel={confirmLabel(preview, frees.isError && !frees.isFetching, held)}
      blocked={blocked}
      disarmed={!blocked && !said}
      pending={release.isPending || frees.isFetching || plan.isFetching}
      consequence={
        <Stack gap="md">
          <div className={classes.effect} data-counting={frees.isFetching || undefined} aria-live="polite">
            {preview ? <Reach preview={preview} held={held} /> : null}
            {frees.isFetching ? <Text size="sm">Counting what would be deleted…</Text> : null}
            {frees.isError && !frees.isFetching ? (
              <>
                <Text size="sm">How many records would be deleted is not known.</Text>
                <ErrorState variant="inline" error={frees.error} onRetry={() => void frees.refetch()} />
              </>
            ) : null}
          </div>
          {held ? <Text size="sm">A second person must approve it first. Until then nothing is deleted.</Text> : null}
          <Textarea
            label="Why it is released"
            description="Needed before you can release. Kept with the hold."
            autosize
            minRows={2}
            maxLength={1000}
            value={reason}
            onChange={(event) => setReason(event.currentTarget.value)}
          />
          {failed ? <ErrorState variant="inline" error={failed} /> : null}
        </Stack>
      }
      onConfirm={run}
    />
  );
}
