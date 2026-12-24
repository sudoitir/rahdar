import { Button } from '@mantine/core';
import {
  IconCircleCheck,
  IconCircleDashed,
  IconClockHour4,
  IconHandStop,
  IconPlayerPause,
  IconPlugConnectedX,
  type Icon,
} from '@tabler/icons-react';
import { Link } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { problemSlug } from '../../kernel/approvals/api.ts';
import type { Operation } from '../../kernel/operations/api.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { absoluteLabel, elapsedLabel } from '../../kernel/time/time.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { operationPath } from '../../ui/held.ts';
import { ICON } from '../../ui/icons.ts';
import { Notice } from '../../ui/Notice.tsx';
import classes from './Destinations.module.css';
import { lossText, usedUp, type State } from './destinations.ts';
import { FORWARD, type Destination } from './destinationsApi.ts';

const MARKS: Readonly<Record<State, Icon>> = {
  current: IconCircleCheck,
  new: IconCircleDashed,
  late: IconClockHour4,
  chain: IconClockHour4,
  failing: IconPlugConnectedX,
  refused: IconHandStop,
  paused: IconPlayerPause,
};
const TONES: Readonly<Partial<Record<State, 'warning' | 'danger'>>> = {
  failing: 'danger',
  refused: 'danger',
  paused: 'warning',
  late: 'warning',
};

/** The mark of a state: another shape for each. The words beside it say the same. */
export function StateMark({ state, large = false }: Readonly<{ state: State; large?: boolean }>) {
  const Shape = MARKS[state];
  return (
    <span className={classes.mark} data-tone={TONES[state]}>
      <Shape size={large ? '2.5rem' : ICON.lg} aria-hidden />
    </span>
  );
}

function toneOf(used: number) {
  if (used >= 0.8) return 'danger';
  return used >= 0.5 ? 'warning' : undefined;
}

/** How long the oldest record that waits is kept, and how much of that has passed. */
export function TimeLeft({ destination, now }: Readonly<{ destination: Destination; now: number }>) {
  const { waitingSince, keptUntil } = destination.delivery;
  if (!waitingSince) return null;
  const used = usedUp(destination, now);
  return (
    <div className={classes.time}>
      {used === undefined ? null : (
        <div className={classes.track} aria-hidden>
          <span className={classes.passed} data-tone={toneOf(used)} style={{ inlineSize: `${used * 100}%` }} />
        </div>
      )}
      <p className={classes.ends}>
        <span title={absoluteLabel(waitingSince)}>Waiting for {elapsedLabel(now - Date.parse(waitingSince))}</span>
        <span className={classes.lost} title={keptUntil ? absoluteLabel(keptUntil) : undefined}>
          {lossText(destination, now)}
        </span>
      </p>
    </div>
  );
}

/** The way back from a destination to all of them. */
export function AllDestinations() {
  return (
    <Link to="/admin" search={{ tab: 'destinations' } as never} className={classes.parent}>
      Destinations
    </Link>
  );
}

/** For somebody who may not read the destinations: what they lack, and who can give it. */
export function NotAllowed() {
  return (
    <Notice tone="neutral" title="You cannot see audit destinations">
      It needs the {FORWARD} permission. An administrator can grant it to one of your roles.
    </Notice>
  );
}

/** The changes that wait: nothing happens to a destination until somebody else decides. */
export function ChangesWait({ changes, now }: Readonly<{ changes: readonly Operation[]; now: number }>) {
  return changes.map((change) => (
    <Notice
      key={change.id}
      tone="info"
      title="Waits for a second person"
      action={
        <Button component={Link} to={operationPath(change.id)} variant="default" size="xs">
          View request
        </Button>
      }
    >
      {change.summary}. Asked by {change.username}, <Ago at={change.askedAt} now={now} />.
    </Notice>
  ));
}

const REFUSED: Readonly<Record<string, string>> = {
  'audit-destination-limit': 'There are as many destinations as there can be',
  'audit-destination-releases-differ': 'The upgrade is not finished',
  'audit-chain-busy': 'Old audit records are being deleted',
  'audit-destination-nothing-to-resend': 'There is nothing to send again',
  'stale-preview': 'It was changed in the meantime',
  'audit-entry-not-refused': 'It no longer refuses this entry',
};

/** Why a change was not made: in words of its own when the reason is one that passes. */
export function ChangeError({ error }: Readonly<{ error: ApiError }>) {
  const title = REFUSED[problemSlug(error) ?? ''];
  if (!title) return <ErrorState variant="inline" error={error} />;
  return (
    <Notice tone="warning" title={title}>
      {error.message}
    </Notice>
  );
}
