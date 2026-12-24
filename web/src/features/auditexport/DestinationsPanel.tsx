import { Anchor, Button, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { absoluteLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import classes from './Destinations.module.css';
import {
  addressOf,
  causeOf,
  causeText,
  entries,
  KINDS,
  leadOf,
  stateOf,
  stateWords,
  worstFirst,
} from './destinations.ts';
import {
  destinationPath,
  FORWARD,
  MOST,
  useDestinations,
  usePendingChanges,
  type Destination,
} from './destinationsApi.ts';
import { ChangesWait, NotAllowed, StateMark, TimeLeft } from './destinationParts.tsx';

/** Why it stands as it does, in one line. */
function whyText(destination: Destination, now: number): string | undefined {
  const { delivery } = destination;
  const cause = causeOf(delivery.lastError);
  switch (stateOf(destination, now)) {
    case 'refused':
      return `It refuses entry ${delivery.refusedEntry}. What follows waits.`;
    case 'failing':
      return cause && causeText(cause);
    default:
      return undefined;
  }
}

function Row({ destination, now }: Readonly<{ destination: Destination; now: number }>) {
  const { delivery } = destination;
  const why = whyText(destination, now);
  return (
    <li className={classes.item}>
      <div className={classes.about}>
        <Anchor component={Link} to={destinationPath(destination.id)} size="sm" className={classes.name}>
          {destination.name}
        </Anchor>
        <p className={classes.quiet}>
          {KINDS[destination.kind]}, {addressOf(destination)}
        </p>
      </div>
      <div className={classes.stands}>
        <StateMark state={stateOf(destination, now)} />
        <p className={classes.state}>{stateWords(destination, now)}</p>
        {why ? <p className={classes.why}>{why}</p> : null}
        {delivery.waitingEntries > 0 ? (
          <p className={classes.quiet}>{entries(delivery.waitingEntries)} waiting</p>
        ) : null}
      </div>
      {delivery.waitingSince ? (
        <TimeLeft destination={destination} now={now} />
      ) : (
        <p className={classes.quiet}>
          {delivery.deliveredAt ? (
            <>
              Last {delivery.confirmed ? 'delivered' : 'written'} <Ago at={delivery.deliveredAt} now={now} />
            </>
          ) : (
            'Nothing delivered yet'
          )}
        </p>
      )}
    </li>
  );
}

function List({ destinations, now }: Readonly<{ destinations: readonly Destination[]; now: number }>) {
  const { text, more } = leadOf(destinations, now);
  return (
    <>
      <p className={classes.lead}>
        {text}
        {more ? (
          <>
            {' '}
            <span className={classes.leadMore}>{more}</span>
          </>
        ) : null}
      </p>
      <ul className={classes.list} aria-label="Destinations">
        {worstFirst(destinations, now).map((destination) => (
          <Row key={destination.id} destination={destination} now={now} />
        ))}
      </ul>
    </>
  );
}

/** Administration, Audit trail, Destinations: which tools receive the trail, and whether each is up to date. */
export function DestinationsPanel() {
  useDisplayZone();
  const now = useServerNow(10_000);
  const { can, loading } = useCan();
  const allowed = loading || can(FORWARD);
  const mayRead = !loading && allowed;
  const query = useDestinations(mayRead);
  const pending = usePendingChanges(mayRead);
  const destinations = query.data;

  let verdict: GateVerdict = permissionGate(allowed, FORWARD, { loading, scope: 'installation' });
  if (destinations && destinations.length >= MOST) {
    verdict = { kind: 'blocked', reason: `There are ${MOST} destinations, as many as there can be. Delete one first.` };
  }
  const add = (
    <PermissionGate verdict={verdict} what="adding a destination">
      {verdict.kind === 'allowed' ? (
        <Button component={Link} to="/admin/audit-destinations/new" size="xs">
          Add a destination
        </Button>
      ) : (
        <Button size="xs" disabled>
          Add a destination
        </Button>
      )}
    </PermissionGate>
  );

  return (
    <Section title="Destinations" actions={add} description="The security tools that receive the audit trail.">
      {allowed ? null : <NotAllowed />}
      {mayRead && query.isPending ? <LoadingState label="Loading destinations" blockSize="16rem" /> : null}
      {query.isError && !destinations ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : null}
      {query.isError && destinations ? (
        <Notice
          tone="warning"
          title="The destinations could not be refreshed"
          action={
            <Button variant="default" size="xs" onClick={() => void query.refetch()}>
              Retry
            </Button>
          }
        >
          This is how they stood {absoluteLabel(query.dataUpdatedAt)}.
        </Notice>
      ) : null}
      {pending.isError ? (
        <Text size="sm">Whether a change waits for a second person could not be read.</Text>
      ) : (
        <ChangesWait changes={pending.data ?? []} now={now} />
      )}
      {destinations?.length === 0 ? (
        <EmptyState
          kind="empty"
          title="The audit trail stays here"
          description="Send it to a security tool as well, so a copy exists that nobody can change here."
        />
      ) : null}
      {destinations && destinations.length > 0 ? <List destinations={destinations} now={now} /> : null}
    </Section>
  );
}
