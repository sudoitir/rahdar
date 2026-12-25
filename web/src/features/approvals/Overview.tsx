import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import type { GateStatus, HeldOperationSummary } from '../../kernel/approvals/api.ts';
import { remainingLabel } from '../../kernel/approvals/words.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { elapsedLabel, useServerNow } from '../../kernel/time/time.ts';
import { useMe } from '../../kernel/auth/api.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { operationPath } from '../../ui/held.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { formatNumber } from '../../ui/number.ts';
import type { Activity } from './api.ts';
import classes from './Overview.module.css';
import { ofChanges, periodTitle, upper } from './tried.ts';
import { Days } from './Tried.tsx';

const HOUR = 3_600_000;

/** Whether approvals are on and what waits: the one line to read first. */
export function Standing({
  status,
  waiting,
  known,
  activity,
}: Readonly<{
  status: GateStatus;
  /** What the reader may see of it. */
  waiting: readonly Waits[];
  /** Whether that was read: without it, nothing listed does not mean that nothing waits. */
  known: boolean;
  /** Counts all that waits; only for somebody who manages the policies. */
  activity?: Activity;
}>) {
  const now = useServerNow(30_000);
  if (!status.enforcing) return null;
  const count = activity?.waiting ?? waiting.length;
  // Break-glass holds nothing new, as the banner says; what was asked before goes on waiting.
  if (status.breakGlass && count === 0) return null;
  const oldest = activity?.oldestWaitingAt
    ? Date.parse(activity.oldestWaitingAt)
    : Math.min(...waiting.map(({ requestedAt }) => Date.parse(requestedAt)));
  const age = count > 0 && Number.isFinite(oldest) ? elapsedLabel(now - oldest) : undefined;
  const first =
    count === 0
      ? 'Approvals are on.'
      : count === 1
        ? '1 change waits for a second person.'
        : `${formatNumber(count)} changes wait for a second person.`;
  const then =
    count === 0
      ? activity
        ? 'Nothing waits.'
        : known
          ? 'Nothing waits for you.'
          : ''
      : age
        ? count === 1
          ? `Asked ${age} ago.`
          : `The oldest was asked ${age} ago.`
        : '';
  return (
    <p className={classes.status}>
      {first} <span className={classes.then}>{then}</span>
    </p>
  );
}

/** A change that waits, as its row says it: a request, or what the policies' own list knows of one. */
export type Waits = Pick<HeldOperationSummary, 'id' | 'summary' | 'requesterUsername' | 'requestedAt' | 'expiresAt'> &
  Partial<Pick<HeldOperationSummary, 'requesterId' | 'approvers'>>;

function whoCan({ approvers }: Waits): { text: string; few?: boolean } {
  if (!approvers) return { text: '' };
  const { usernames, more } = approvers;
  if (usernames.length === 0) return { text: 'Nobody', few: true };
  if (more) return { text: `More than ${usernames.length} people` };
  if (usernames.length === 1) return { text: `Only ${usernames[0]}`, few: true };
  return { text: usernames.length === 2 ? usernames.join(', ') : `${usernames.length} people` };
}

/** Everything that waits, whatever it changes, the one that expires first at the top. */
export function Waiting({ requests, activity }: Readonly<{ requests: readonly Waits[]; activity?: Activity }>) {
  const now = useServerNow(30_000);
  const me = useMe();
  const unlisted = (activity?.waiting ?? 0) - requests.length;
  if (requests.length === 0) return null;
  const left = (request: Waits) => Date.parse(request.expiresAt) - now;
  const mine = (request: Waits) => request.requesterId !== undefined && request.requesterId === me.data?.id;
  const columns: Column<Waits>[] = [
    {
      id: 'change',
      header: 'Change',
      accessor: (r) => r.summary,
      cell: (r) => (
        <Anchor component={Link} to={operationPath(r.id)} size="sm">
          {r.summary}
        </Anchor>
      ),
      kind: 'text',
      priority: 'essential',
      wrap: true,
      grow: true,
    },
    {
      id: 'by',
      header: 'Asked by',
      accessor: (r) => (mine(r) ? 'You' : r.requesterUsername),
      cell: (r) => (
        <>
          {mine(r) ? 'You' : r.requesterUsername},{' '}
          <span className={classes.quiet}>
            <Ago at={r.requestedAt} now={now} />
          </span>
        </>
      ),
      kind: 'text',
      priority: 'high',
      grow: false,
      min: 20,
      max: 24,
    },
    {
      id: 'can',
      header: 'Can decide',
      accessor: (r) => whoCan(r).text,
      cell: (r) => {
        const { text, few } = whoCan(r);
        return <span className={few ? classes.few : undefined}>{text}</span>;
      },
      kind: 'text',
      priority: 'high',
      wrap: true,
      grow: false,
      max: 26,
    },
    {
      id: 'left',
      header: 'Expires in',
      accessor: (r) => remainingLabel(left(r)),
      cell: (r) => <span className={left(r) < HOUR ? classes.few : undefined}>{remainingLabel(left(r))}</span>,
      kind: 'text',
      priority: 'essential',
      grow: false,
      max: 12,
    },
  ];
  return (
    <div>
      <DataTable
        variant="static"
        label="Waiting now"
        columnsMenu={false}
        columns={columns}
        data={[...requests]}
        rowKey={(request) => request.id}
        empty={null}
      />
      {unlisted > 0 ? (
        <p className={classes.unlisted}>
          {formatNumber(unlisted)} more {unlisted === 1 ? 'waits' : 'wait'}, not listed here.
        </p>
      ) : null}
    </div>
  );
}

/** The built-in roles are named in capitals, as the server keeps them. */
const roleWords = (name: string) => (/^[A-Z_]+$/.test(name) ? upper(name.toLowerCase().replaceAll('_', ' ')) : name);

/** Who can approve everywhere, by name; their roles only for whoever administers users. */
export function Approvers({ activity }: Readonly<{ activity: Activity }>) {
  const { approvers, moreApprovers } = activity;
  const roles = approvers.some((person) => person.roles);
  return (
    <Section
      title="Who can approve"
      headingLevel={3}
      actionsBeside
      actions={
        roles ? (
          <Anchor component={Link} to="/admin" search={{ tab: 'users' } as never} size="sm">
            Users
          </Anchor>
        ) : undefined
      }
    >
      <ul className={classes.people}>
        {approvers.map(({ username, roles: held }) => (
          <li key={username} className={classes.person}>
            <span>{username}</span>
            {held ? <span className={classes.quiet}>{held.map(roleWords).join(', ')}</span> : null}
          </li>
        ))}
        {moreApprovers ? <li className={classes.quiet}>and more</li> : null}
      </ul>
      {approvers.length < 2 ? <p className={classes.few}>Two are needed: nobody approves their own request.</p> : null}
    </Section>
  );
}

/** How much waited lately, and how that ended. */
export function Lately({ activity }: Readonly<{ activity: Activity }>) {
  const now = useServerNow(30_000);
  const { held, rejected, expired, medianDecisionSeconds: median, days } = activity;
  return (
    <Section title={periodTitle(activity, now)} headingLevel={3}>
      <p className={classes.lately}>
        {activity.changes === 0 ? 'Nobody changed anything.' : `${upper(ofChanges(held, activity))} waited.`}
      </p>
      <Days days={days} word="waited" />
      {held > 0 ? (
        <DescriptionList
          items={[
            { term: 'Rejected', value: rejected },
            { term: 'Expired', value: expired },
            ...(median == null ? [] : [{ term: 'Half decided within', value: elapsedLabel(median * 1000) }]),
          ]}
        />
      ) : null}
    </Section>
  );
}
