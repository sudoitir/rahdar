import { Anchor, Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { operationPath } from '../../ui/held.ts';
import { Notice } from '../../ui/Notice.tsx';
import { formatNumber } from '../../ui/number.ts';
import { HOLD, holdPath, useActiveHolds, type Hold, type PendingRelease } from './api.ts';
import classes from './Holds.module.css';
import { shortReason } from './holds.ts';

/** The way back from a hold to all of them. */
export function AllHolds() {
  return (
    <Link to="/admin" search={{ tab: 'legal-holds' } as never} className={classes.parent}>
      Legal holds
    </Link>
  );
}

/** For somebody who may not read the holds: what they lack, and who can give it. */
export function NotAllowed() {
  return (
    <Notice tone="neutral" title="You cannot see legal holds">
      It needs the {HOLD} permission. An administrator can grant it to one of your roles.
    </Notice>
  );
}

/** A release that waits: the hold keeps its records until somebody else decides. */
export function ReleaseWaits({ release }: Readonly<{ release: PendingRelease }>) {
  const now = useServerNow(30_000);
  return (
    <Notice
      tone="info"
      title="Its release waits for a second person"
      action={
        <Button component={Link} to={operationPath(release.requestId)} variant="default" size="xs">
          View request
        </Button>
      }
    >
      Asked by {release.requestedBy}, <Ago at={release.requestedAt} now={now} />. Until then it keeps its records.
    </Notice>
  );
}

/** A hold by its reason, as a link to its page. */
export function HoldLink({ hold }: Readonly<{ hold: Hold }>) {
  return (
    <Anchor component={Link} to={holdPath(hold.id)} size="sm">
      {shortReason(hold.reason)}
    </Anchor>
  );
}

/** Beside the retention of the audit trail: how many holds keep records past it. Nothing for who may not know. */
export function HoldsOnTrail() {
  const { can, loading } = useCan();
  const allowed = !loading && can(HOLD);
  const holds = useActiveHolds(allowed);
  if (!allowed || !(holds.isError || holds.data?.active)) return null;
  const count = holds.data?.active;
  return (
    <Notice
      tone={holds.isError ? 'warning' : 'info'}
      title={
        count === undefined
          ? 'Legal holds could not be read'
          : `${formatNumber(count)} legal ${count === 1 ? 'hold keeps' : 'holds keep'} audit records`
      }
      action={
        <Button component={Link} to="/admin" search={{ tab: 'legal-holds' } as never} variant="default" size="xs">
          View legal holds
        </Button>
      }
    >
      {count === undefined
        ? 'Some audit records may stay past their retention.'
        : 'They stay past the retention until their hold is released.'}
    </Notice>
  );
}
