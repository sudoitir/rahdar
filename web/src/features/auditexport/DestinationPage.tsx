import { useState } from 'react';
import { Button, Group, Text } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../kernel/api/unreadable.ts';
import { problemSlug } from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { AdminPage } from '../../kernel/shell/AdminPage.tsx';
import { Ago } from '../../kernel/time/Ago.tsx';
import { absoluteLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { formatNumber } from '../../ui/number.ts';
import { Snippet } from '../../ui/RemedyBlock.tsx';
import { Section } from '../../ui/Section.tsx';
import { WithSide } from '../../ui/WithSide.tsx';
import classes from './Destinations.module.css';
import { DeleteDialog, LeaveOutDialog, PauseDialog } from './destinationDialogs.tsx';
import {
  addressOf,
  adviceFor,
  causeOf,
  causeOfTest,
  causeText,
  entries,
  KINDS,
  splunkSearch,
  stateOf,
  stateWords,
  switched,
  type Cause,
} from './destinations.ts';
import {
  destinationPath,
  FORWARD,
  useChangeDestination,
  useDestination,
  useLastTest,
  usePendingChanges,
  useSendTest,
  type Destination,
} from './destinationsApi.ts';
import { ResendDialog } from './ResendDialog.tsx';
import { ChangeError, ChangesWait, NotAllowed, StateMark, TimeLeft } from './destinationParts.tsx';

const RESUME: ActionVerb = { verb: 'Resume', past: 'Resumed', progressive: 'Resuming' };

/** What is known once a test was sent, and where to look for it. */
function Arrived({ destination }: Readonly<{ destination: Destination }>) {
  switch (destination.kind) {
    case 'SYSLOG':
      return (
        <>
          Syslog confirms nothing, so look for it there: a message with <code>seq="0"</code> and{' '}
          <code>"test":true</code>.
        </>
      );
    case 'WEBHOOK':
      return <>The receiver answered that it has it.</>;
    case 'SPLUNK_HEC':
      return (
        <div className={classes.found}>
          <p>Find it with:</p>
          <Snippet
            code={`${splunkSearch(destination.settings.sourceType)} body.test=true`}
            label="Search for the test record"
          />
        </div>
      );
    case 'ELASTIC':
      return (
        <div className={classes.found}>
          <p>Find it with:</p>
          <Snippet
            code={`GET ${destination.settings.index}/_search?q=body.test:true`}
            label="Search for the test record"
          />
        </div>
      );
  }
}

function TestOutcome({ destination, now }: Readonly<{ destination: Destination; now: number }>) {
  const test = useLastTest(destination.id);
  if (!test) return null;
  if (test.pending) {
    return (
      <Notice tone="info" title="Sending a test record">
        This takes up to 30 seconds.
      </Notice>
    );
  }
  if (problemSlug(test.error) === 'stale-preview') {
    return (
      <Notice tone="warning" title="No test record was sent">
        The destination was changed at the same moment. Look at it, then send a test again.
      </Notice>
    );
  }
  if (test.error) return <ErrorState variant="inline" error={test.error} />;
  const when = <Ago at={new Date(test.at).toISOString()} now={now} />;
  if (test.result?.sent) {
    return (
      <Notice
        tone="info"
        title={
          destination.delivery.confirmed ? 'The test record arrived' : 'The test record was written to the connection'
        }
      >
        <Arrived destination={destination} /> <span className={classes.quiet}>Sent {when}.</span>
      </Notice>
    );
  }
  const cause = causeOfTest(test.result?.reason, test.result?.message);
  return (
    <Notice tone="danger" title="The test record did not arrive">
      {causeText(cause)} {adviceFor(destination, cause)} <span className={classes.quiet}>Tried {when}.</span>
    </Notice>
  );
}

function titleOf(destination: Destination, now: number): string {
  const { delivery } = destination;
  switch (stateOf(destination, now)) {
    case 'refused':
      return `It refuses entry ${delivery.refusedEntry}`;
    case 'late':
    case 'paused':
      return delivery.waitingEntries > 0
        ? `${stateWords(destination, now)}, ${entries(delivery.waitingEntries)} behind`
        : stateWords(destination, now);
    default:
      return stateWords(destination, now);
  }
}

/** Why it is not up to date, and what to do. */
function Why({ destination, cause, now }: Readonly<{ destination: Destination; cause?: Cause; now: number }>) {
  const { delivery } = destination;
  const tried = delivery.nextAttemptAt && Date.parse(delivery.nextAttemptAt) > now ? delivery.nextAttemptAt : undefined;
  switch (stateOf(destination, now)) {
    case 'current':
      return delivery.confirmed ? null : <p>Syslog confirms nothing: up to date means written to the connection.</p>;
    case 'new':
      return <p>It gets every audit record from {absoluteLabel(destination.createdAt)} on.</p>;
    case 'late':
      return <p>Nothing fails. It gets the oldest entries first.</p>;
    case 'chain':
      return <p>New records have no entry in the audit chain yet, so they cannot be sent. Look under Integrity.</p>;
    case 'paused':
      return <p>It gets nothing until somebody resumes it.</p>;
    case 'refused':
      return (
        <>
          <p>
            {cause ? `${causeText(cause)} ${adviceFor(destination, cause)} ` : null}
            {delivery.waitingEntries > 1 ? `${entries(delivery.waitingEntries - 1)} behind it wait.` : null}
          </p>
          <p>If the tool can never take this one, leave it out, and the others arrive.</p>
        </>
      );
    case 'failing':
      return (
        <p>
          {cause ? `${causeText(cause)} ${adviceFor(destination, cause)}` : null}{' '}
          <span className={classes.quiet}>
            Failed {formatNumber(delivery.failures)} {delivery.failures === 1 ? 'time' : 'times'} in a row.{' '}
            {tried ? (
              <>
                Next try <Ago at={tried} now={now} future />.
              </>
            ) : (
              'It is tried again now.'
            )}
          </span>
        </p>
      );
  }
}

function connection(destination: Destination): DescriptionItem[] {
  const { kind, settings, hasPath, secretsSet } = destination;
  const names: Readonly<Record<string, string>> = {
    signingKey: 'Signing key',
    token: 'Token',
    apiKey: 'API key',
    password: 'Password',
  };
  return [
    { term: 'Kind', value: KINDS[kind] },
    {
      term: 'Address',
      value: settings.url ?? addressOf(destination),
      hint: hasPath ? 'With a path, which is not shown' : undefined,
    },
    ...(settings.index ? [{ term: 'Index', value: settings.index }] : []),
    ...(settings.sourceType ? [{ term: 'Source type', value: settings.sourceType }] : []),
    ...(settings.username ? [{ term: 'User name', value: settings.username }] : []),
    ...secretsSet.map((name) => ({ term: names[name] ?? name, value: 'Stored, not shown' })),
    {
      term: 'Trusts',
      value: settings.caPem ? 'Well-known authorities, and the certificate you added' : 'Well-known authorities',
    },
    ...(kind === 'SYSLOG'
      ? [
          { term: 'Facility', value: String(settings.facility ?? 13) },
          { term: 'Structured data id', value: settings.structuredDataId ?? 'audit@32473' },
          { term: 'Sender name', value: settings.hostname ?? 'Not set' },
        ]
      : []),
    { term: 'Added', value: absoluteLabel(destination.createdAt) },
  ];
}

type Open = 'pause' | 'delete' | 'resend' | { leaveOut: number };

function Standing({
  destination,
  query,
}: Readonly<{ destination: Destination; query: ReturnType<typeof useDestination> }>) {
  const now = useServerNow(5_000);
  const pending = usePendingChanges();
  const test = useSendTest();
  const last = useLastTest(destination.id);
  const change = useChangeDestination(destination.id);
  const [open, setOpen] = useState<Open>();
  const { delivery, enabled, name } = destination;
  const state = stateOf(destination, now);
  const close = () => setOpen(undefined);
  const waits = pending.data?.filter(({ summary }) => summary.includes(name)) ?? [];
  const refused = delivery.refusedEntry;

  const resume = () =>
    change.mutate(switched(destination, true), {
      onSuccess: () => notify.succeeded({ action: RESUME, subject: name }),
      onError: (error: ApiError) => {
        if (heldOf(error)) notify.settle(error, { action: RESUME, subject: name, cause: error.message, next: '' });
      },
    });

  return (
    <AdminPage
      section="destinations"
      title={name}
      meta={
        <span>
          {KINDS[destination.kind]}, {addressOf(destination)}
        </span>
      }
      actions={
        <Group gap="xs">
          <Button variant="default" loading={last?.pending ?? false} onClick={() => test.mutate(destination.id)}>
            Send a test
          </Button>
          <Button variant="default" component={Link} to={`${destinationPath(destination.id)}/edit`}>
            Edit
          </Button>
          {enabled ? (
            <Button variant="default" onClick={() => setOpen('pause')}>
              Pause…
            </Button>
          ) : (
            <Button loading={change.isPending} onClick={resume}>
              Resume
            </Button>
          )}
          <Button variant="danger" onClick={() => setOpen('delete')}>
            Delete…
          </Button>
        </Group>
      }
    >
      <NotRefreshed query={query} />
      {pending.isError ? <Text size="sm">Whether a change waits for a second person could not be read.</Text> : null}
      <ChangesWait changes={waits} now={now} />
      {change.error && !heldOf(change.error) ? <ChangeError error={change.error} /> : null}
      <TestOutcome destination={destination} now={now} />
      <WithSide
        sideLabel="Connection"
        side={
          <Section title="Connection">
            <DescriptionList items={connection(destination)} />
          </Section>
        }
      >
        <div className={classes.verdict}>
          <StateMark state={state} large />
          <div className={classes.said}>
            <h2 className={classes.title}>{titleOf(destination, now)}</h2>
            <Why destination={destination} cause={causeOf(delivery.lastError)} now={now} />
            {state === 'current' || state === 'new' ? null : <TimeLeft destination={destination} now={now} />}
            {refused == null || !enabled ? null : (
              <div>
                <Button variant="danger" size="xs" onClick={() => setOpen({ leaveOut: refused })}>
                  Leave entry {refused} out…
                </Button>
              </div>
            )}
          </div>
        </div>
        <Section
          title="Delivery"
          actionsBeside
          actions={
            delivery.deliveredAt ? (
              <Button variant="default" size="xs" onClick={() => setOpen('resend')}>
                Send again from a date…
              </Button>
            ) : undefined
          }
        >
          <DescriptionList
            aligned
            items={[
              {
                term: delivery.confirmed ? 'Last delivered' : 'Last written',
                value: delivery.deliveredAt ? (
                  <>
                    Entry {delivery.deliveredEntry}, <Ago at={delivery.deliveredAt} now={now} />
                  </>
                ) : (
                  'Nothing yet'
                ),
              },
              {
                term: 'Waiting',
                value: delivery.waitingEntries > 0 ? entries(delivery.waitingEntries) : 'Nothing',
                hint: delivery.waitingSince
                  ? `The oldest record is from ${absoluteLabel(delivery.waitingSince)}`
                  : undefined,
              },
            ]}
          />
        </Section>
      </WithSide>
      <PauseDialog destination={destination} opened={open === 'pause'} onClose={close} />
      <DeleteDialog destination={destination} opened={open === 'delete'} onClose={close} />
      {open === 'resend' ? <ResendDialog destination={destination} onClose={close} /> : null}
      {typeof open === 'object' ? (
        <LeaveOutDialog destination={destination} entry={open.leaveOut} opened onClose={close} />
      ) : null}
    </AdminPage>
  );
}

/** One destination: whether it is up to date, why not, what to do, and what it is. */
export function DestinationPage() {
  useDisplayZone();
  const { destinationId } = useParams({ strict: false }) as { destinationId: string };
  const { can, loading } = useCan();
  const allowed = !loading && can(FORWARD);
  const query = useDestination(destinationId, allowed);
  if (query.data && !unreadable(query)) return <Standing destination={query.data} query={query} />;
  return (
    <AdminPage section="destinations" title="Audit destination">
      <Missing query={query} loading={loading} allowed={allowed} />
    </AdminPage>
  );
}

/** What stands in place of a destination that is not there: it loads, may not be read, is gone or could not be read. */
export function Missing({
  query,
  loading,
  allowed,
}: Readonly<{ query: ReturnType<typeof useDestination>; loading: boolean; allowed: boolean }>) {
  if (!loading && !allowed) return <NotAllowed />;
  if (!query.isError) return <LoadingState label="Loading the destination" blockSize="24rem" />;
  if (query.error.status === 404 || query.error.status === 400) {
    return (
      <EmptyState
        kind="empty"
        title="There is no such destination"
        description="Somebody may have deleted it. Choose one from the list."
      />
    );
  }
  return <ErrorState error={query.error} onRetry={() => void query.refetch()} />;
}
