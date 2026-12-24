import { Anchor, Button, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useHeldList, type GateStatus, type HeldOperationSummary } from '../../kernel/approvals/api.ts';
import type { Approver, useActivity } from '../../kernel/approvals/interim.ts';
import { remainingLabel } from '../../kernel/approvals/words.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { elapsedLabel, useServerNow } from '../../kernel/time/time.ts';
import { operationPath } from '../../ui/held.ts';
import { Row, Rows } from '../../ui/ListRows.tsx';
import { formatNumber } from '../../ui/number.ts';
import { Section } from '../../ui/Section.tsx';
import classes from './Overview.module.css';

export type Activity = ReturnType<typeof useActivity>;

/** Whether approvals are on, what waits, and how much was held lately. */
export function Standing({
  status,
  waiting,
  activity,
}: Readonly<{ status: GateStatus; waiting: readonly HeldOperationSummary[]; activity: Activity }>) {
  const now = useServerNow(30_000);
  if (!status.enforcing) return null;
  const oldest = waiting.at(-1);
  const count = waiting.length === 1 ? '1 change waits' : `${waiting.length} changes wait`;
  return (
    <div>
      <p className={classes.status}>
        {oldest
          ? `On. ${count}, the oldest for ${elapsedLabel(now - Date.parse(oldest.requestedAt))}.`
          : 'On. Nothing waits.'}
      </p>
      {activity.ready ? (
        <p className={classes.lately}>
          {formatNumber(activity.held)} of {formatNumber(activity.total)} changes were held in the last 30 days.
        </p>
      ) : null}
    </div>
  );
}

export function useWaiting() {
  const list = useHeldList('DECIDABLE', 50);
  return list.data?.pages.flatMap((page) => page.items) ?? [];
}

/** Everything that waits here, whatever it changes, each with the way to its decision. */
export function Waiting({
  requests,
  approvers,
}: Readonly<{ requests: readonly HeldOperationSummary[]; approvers?: readonly Approver[] }>) {
  const now = useServerNow(30_000);
  return (
    <Section title="Waiting now" headingLevel={3}>
      {requests.length === 0 ? (
        <Text size="sm" c="dimmed">
          Nothing waits for a second person.
        </Text>
      ) : (
        <Rows label="Waiting now">
          {requests.map((request) => {
            const others = approvers?.filter((a) => a.id !== request.requesterId);
            return (
              <Row
                key={request.id}
                title={
                  <Anchor component={Link} to={operationPath(request.id)} size="sm">
                    {request.summary}
                  </Anchor>
                }
                facts={
                  <>
                    {request.requesterUsername}, <Ago at={request.requestedAt} now={now} />.{' '}
                    {remainingLabel(Date.parse(request.expiresAt) - now)} left.
                    {others?.length === 1 ? (
                      <span className={classes.few}> Only {others[0]!.name} can decide it.</span>
                    ) : null}
                  </>
                }
                action={
                  <Button
                    component={Link}
                    to={operationPath(request.id)}
                    variant="default"
                    size="xs"
                    aria-label={`Review: ${request.summary}`}
                  >
                    Review
                  </Button>
                }
              />
            );
          })}
        </Rows>
      )}
    </Section>
  );
}

/** Who can approve on every cluster, by name. */
export function Approvers({ people }: Readonly<{ people: readonly Approver[] }>) {
  return (
    <Section
      title="Who can approve"
      headingLevel={3}
      actionsBeside
      actions={
        <Anchor component={Link} to="/admin" search={{ tab: 'users' } as never} size="sm">
          Users
        </Anchor>
      }
    >
      <ul className={classes.people}>
        {people.map((person) => (
          <li key={person.id} className={classes.person}>
            <span>{person.name}</span>
            <span className={classes.role}>{person.role}</span>
          </li>
        ))}
      </ul>
      <Text
        size="xs"
        c={people.length < 2 ? undefined : 'dimmed'}
        className={people.length < 2 ? classes.few : undefined}
      >
        {people.length < 2
          ? 'Two are needed: nobody approves their own request.'
          : 'Nobody approves their own request.'}
      </Text>
    </Section>
  );
}

/** How many changes a policy held lately, beside how many there were. */
export function HeldLately({ count, total }: Readonly<{ count: number; total: number }>) {
  if (count === 0) return <>None</>;
  return (
    <span className={classes.held}>
      {formatNumber(count)}
      <span className={classes.share} aria-hidden>
        <span style={{ inlineSize: `${(count / Math.max(total, 1)) * 100}%` }} />
      </span>
    </span>
  );
}
