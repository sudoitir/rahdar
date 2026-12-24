import { useState } from 'react';
import { Button, Group, Text } from '@mantine/core';
import { useParams } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { absoluteLabel, timesInWords, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { HOLD, useFrees, useHold, usePendingReleases, type Hold } from './api.ts';
import classes from './Holds.module.css';
import {
  exactText,
  keptFor,
  lossUnknown,
  records,
  sentence,
  shortReason,
  totals,
  whatText,
  whenText,
} from './holds.ts';
import { MonthBars } from './MonthBars.tsx';
import { AllHolds, NotAllowed, ReleaseWaits } from './parts.tsx';
import { ReleaseHold } from './ReleaseHold.tsx';

/** How many records it keeps, by month, and how many of them nothing else would keep. */
function Keeps({ hold }: Readonly<{ hold: Hold }>) {
  const frees = useFrees(hold.id);
  if (frees.isPending) return <LoadingState label="Counting its records" blockSize="10rem" />;
  if (frees.isError) return <ErrorState variant="inline" error={frees.error} onRetry={() => void frees.refetch()} />;
  const { months, atLeast, retention, purgeRefused } = frees.data;
  if (purgeRefused) {
    return (
      <Notice tone="warning" title="Its records could not be counted">
        No audit record is deleted now. {timesInWords(purgeRefused)}
      </Notice>
    );
  }
  const { due, undelivered, later, kept } = totals(frees.data);
  const all = due + undelivered + later + kept;
  const limit = keptFor(retention);
  let lead = `${sentence(records(all, atLeast))}.`;
  if (all === 0) lead = atLeast ? 'How many records it keeps is not known.' : 'No record matches it now.';
  return (
    <>
      <p className={classes.lead}>
        {lead}{' '}
        {due > 0 && limit ? (
          <span className={classes.leadMore}>
            Without it, {records(due, atLeast)} past {limit} would be deleted.
          </span>
        ) : null}
        {all > 0 && lossUnknown(frees.data) ? (
          <span className={classes.leadMore}>How many would be deleted without it is not known.</span>
        ) : null}
      </p>
      {all === 0 && atLeast ? (
        <Group>
          <Button variant="default" size="xs" loading={frees.isFetching} onClick={() => void frees.refetch()}>
            Count again
          </Button>
        </Group>
      ) : null}
      <MonthBars
        label="Records it keeps by month"
        months={months.map((month) => ({
          month: month.month,
          rows: month.due + month.undelivered + month.later + month.kept,
        }))}
      />
    </>
  );
}

/** How much of a reason the page's title takes. */
const TITLE = 70;

function facts(hold: Hold) {
  return [
    { term: 'Records', value: whatText(hold.records, hold.clusterName) },
    { term: 'Time', value: sentence(whenText(hold.records)), hint: exactText(hold.records) },
    // The title says it already, when it is short.
    ...(shortReason(hold.reason, TITLE) === hold.reason.trim()
      ? []
      : [{ term: 'Why', value: <span className={classes.whole}>{hold.reason}</span> }]),
    { term: 'Placed', value: `By ${hold.placedBy}`, hint: absoluteLabel(hold.placedAt) },
    ...(hold.active
      ? []
      : [
          { term: 'Released', value: `By ${hold.releasedBy}`, hint: absoluteLabel(hold.releasedAt) },
          { term: 'Why released', value: <span className={classes.whole}>{hold.releaseReason}</span> },
        ]),
  ];
}

/** One hold: how much it keeps, why, and its release. */
export function HoldPage() {
  useDisplayZone();
  const { holdId } = useParams({ strict: false }) as { holdId: string };
  const { can, loading } = useCan();
  const allowed = !loading && can(HOLD);
  const query = useHold(holdId, allowed);
  const pending = usePendingReleases(allowed);
  const now = useServerNow(30_000);
  const [releasing, setReleasing] = useState(false);
  const hold = query.data;

  if (!hold) {
    const gone = query.isError && (query.error.status === 404 || query.error.status === 400);
    return (
      <Page>
        <PageHeader title="Legal hold" parent={<AllHolds />} />
        {!loading && !allowed ? <NotAllowed /> : null}
        {(loading || allowed) && query.isPending ? <LoadingState label="Loading the hold" blockSize="24rem" /> : null}
        {gone ? (
          <EmptyState
            kind="empty"
            title="There is no such hold"
            description="Check the address, or choose one from the list."
          />
        ) : null}
        {query.isError && !gone ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : null}
      </Page>
    );
  }

  const waiting = hold.active ? pending.data?.find((release) => release.holdId === hold.id) : undefined;
  return (
    <Page>
      <PageHeader
        title={shortReason(hold.reason, TITLE)}
        parent={<AllHolds />}
        meta={
          <>
            {hold.active ? null : <StatusBadge>Released</StatusBadge>}
            <span>
              Placed <Ago at={hold.placedAt} now={now} /> by {hold.placedBy}
            </span>
          </>
        }
        actions={
          hold.active && !waiting ? (
            <Button variant="danger" onClick={() => setReleasing(true)}>
              Release…
            </Button>
          ) : null
        }
      />
      {query.isError ? (
        <Notice
          tone="warning"
          title="This hold could not be refreshed"
          action={
            <Button variant="default" size="xs" onClick={() => void query.refetch()}>
              Retry
            </Button>
          }
        >
          It may have been released since.
        </Notice>
      ) : null}
      {pending.isError && hold.active ? (
        <Notice tone="warning" title="Waiting releases could not be read">
          The release of this hold may wait for approval.
        </Notice>
      ) : null}
      {waiting ? <ReleaseWaits release={waiting} /> : null}
      {hold.active ? (
        <Section title="What it keeps">
          <Keeps hold={hold} />
        </Section>
      ) : (
        <Text size="sm">Its records are deleted like any other, unless another hold keeps them.</Text>
      )}
      <Section title="The hold">
        <DescriptionList items={facts(hold)} aligned />
      </Section>
      {hold.active ? <ReleaseHold hold={hold} opened={releasing} onClose={() => setReleasing(false)} /> : null}
    </Page>
  );
}
