import { useState } from 'react';
import { Button, Group, SegmentedControl, TextInput } from '@mantine/core';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { absoluteLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { formatNumber } from '../../ui/number.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import {
  HOLD,
  useActiveHolds,
  useAuditRetention,
  usePendingReleases,
  useReleasedHolds,
  type AuditRetention,
  type Hold,
  type HoldPage,
} from './api.ts';
import { ActiveHolds, ReleasedHolds } from './HoldList.tsx';
import classes from './Holds.module.css';
import { keptFor, whatText } from './holds.ts';
import { NotAllowed } from './parts.tsx';

/** From this many on, the list offers a search. */
const MANY = 8;

function leadText(active: number, retention: AuditRetention | undefined): string {
  const limit = retention && keptFor(retention.retention);
  const holds = `${formatNumber(active)} legal ${active === 1 ? 'hold keeps' : 'holds keep'} audit records`;
  if (!retention) return `${active === 0 ? 'No legal hold keeps audit records' : holds}.`;
  if (!limit) return active === 0 ? 'Every audit record is kept.' : `${holds}, and nothing is deleted now anyway.`;
  return active === 0 ? `Audit records are deleted after ${limit}.` : `${holds} past their ${limit}.`;
}

/** What is kept, and when the next records go: the first thing to know. */
function Lead({ page, retention }: Readonly<{ page: HoldPage; retention?: AuditRetention }>) {
  const next = retention?.cutoff && retention.nextPurgeAt;
  return (
    <p className={classes.lead}>
      {leadText(page.active, retention)}
      {next ? <span className={classes.leadMore}> Next deletion {absoluteLabel(next)}.</span> : null}
    </p>
  );
}

function OlderInstances({ page }: Readonly<{ page: HoldPage }>) {
  const count = page.instancesWithoutHolds;
  if (count === 0) return null;
  const run = `${formatNumber(count)} ${count === 1 ? 'instance runs' : 'instances run'} an older release.`;
  return (
    <Notice tone={page.active === 0 ? 'warning' : 'info'} title="The upgrade is not finished">
      {page.active === 0
        ? `${run} The first hold can be placed once none does.`
        : `${run} While a hold is active, they delete no audit records.`}
    </Notice>
  );
}

const matches = (hold: Hold, q: string) =>
  `${hold.reason} ${hold.placedBy} ${whatText(hold.records, hold.clusterName)}`.toLowerCase().includes(q.toLowerCase());

function Active({ page, retention }: Readonly<{ page: HoldPage; retention?: AuditRetention }>) {
  const now = useServerNow(30_000);
  const pending = usePendingReleases();
  const [q, setQ] = useState('');
  const shown = page.data.filter((hold) => matches(hold, q.trim()));
  if (page.data.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="Nothing is held"
        description="A hold keeps chosen audit records, for a dispute or an investigation, until somebody releases it."
      />
    );
  }
  return (
    <>
      {pending.isError ? (
        <Notice
          tone="warning"
          title="Waiting releases could not be read"
          action={
            <Button variant="default" size="xs" onClick={() => void pending.refetch()}>
              Retry
            </Button>
          }
        >
          The release of a hold below may wait for approval.
        </Notice>
      ) : null}
      {page.data.length >= MANY ? (
        <TextInput
          size="xs"
          w="16rem"
          label="Find a hold"
          placeholder="Reason, person or cluster"
          value={q}
          onChange={(event) => setQ(event.currentTarget.value)}
        />
      ) : null}
      {shown.length > 0 ? (
        <ActiveHolds holds={shown} pending={pending.data ?? []} now={now} retention={retention} />
      ) : (
        <EmptyState kind="filtered" title="No hold matches" onClearFilters={() => setQ('')} />
      )}
    </>
  );
}

function Released() {
  const now = useServerNow(30_000);
  const released = useReleasedHolds();
  const holds = released.data?.pages.flatMap((page) => page.data) ?? [];
  if (released.isPending) return <LoadingState label="Loading released holds" blockSize="12rem" />;
  if (released.isError && holds.length === 0) {
    return <ErrorState error={released.error} onRetry={() => void released.refetch()} />;
  }
  if (holds.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="No hold was released"
        description="A released hold stays here, with who ended it and why."
      />
    );
  }
  return (
    <>
      <ReleasedHolds holds={holds} now={now} />
      {released.isError ? <ErrorState variant="inline" error={released.error} /> : null}
      {released.hasNextPage ? (
        <Group>
          <Button
            variant="default"
            size="xs"
            loading={released.isFetchingNextPage}
            onClick={() => void released.fetchNextPage()}
          >
            Show older
          </Button>
        </Group>
      ) : null}
    </>
  );
}

/** The room of the sentence while the holds are read, so that it moves nothing when it arrives. */
function ReservedLead() {
  return (
    <p className={classes.lead} aria-hidden>
      {'\u00a0'}
    </p>
  );
}

/** Administration, Audit trail, Legal holds: what is kept past the retention, why, since when and by whom. */
export function HoldsPanel() {
  useDisplayZone();
  const { view } = useSearch({ strict: false }) as { view?: string };
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const allowed = loading || can(HOLD);
  const mayRead = !loading && allowed;
  const holds = useActiveHolds(mayRead);
  const retention = useAuditRetention(mayRead);
  const page = holds.data;

  let verdict: GateVerdict = permissionGate(allowed, HOLD, { loading, scope: 'installation' });
  if (page && page.active >= page.maxActive) {
    verdict = {
      kind: 'blocked',
      reason: `${formatNumber(page.active)} holds are active, as many as there can be. Release one that has ended first.`,
    };
  }
  const place = (
    <PermissionGate verdict={verdict} what="placing a hold">
      {verdict.kind === 'allowed' ? (
        <Button component={Link} to="/admin/legal-holds/new" size="xs">
          Place a hold
        </Button>
      ) : (
        <Button size="xs" disabled>
          Place a hold
        </Button>
      )}
    </PermissionGate>
  );

  return (
    <Section title="Legal holds" actions={place}>
      {allowed ? null : <NotAllowed />}
      {page ? <Lead page={page} retention={retention.data} /> : null}
      {mayRead && !page && !holds.isError ? <ReservedLead /> : null}
      {retention.isError ? (
        <ErrorState variant="inline" error={retention.error} onRetry={() => void retention.refetch()} />
      ) : null}
      {retention.data?.lastPurgeError ? (
        <Notice tone="warning" title="Old records were not deleted last time">
          {retention.data.lastPurgeError}
        </Notice>
      ) : null}
      {page ? <OlderInstances page={page} /> : null}
      {mayRead ? (
        <div>
          <SegmentedControl
            size="xs"
            aria-label="Which holds"
            data={[
              { value: 'active', label: page ? `Active ${formatNumber(page.active)}` : 'Active' },
              { value: 'released', label: 'Released' },
            ]}
            value={view === 'released' ? 'released' : 'active'}
            onChange={(next) =>
              void navigate({
                to: '.',
                search: (prev: Record<string, unknown>) => ({ ...prev, view: next === 'released' ? next : undefined }),
              } as never)
            }
          />
        </div>
      ) : null}
      {mayRead && view === 'released' ? <Released /> : null}
      {mayRead && view !== 'released' ? (
        <>
          {holds.isPending ? <LoadingState label="Loading legal holds" blockSize="16rem" /> : null}
          {holds.isError ? <ErrorState error={holds.error} onRetry={() => void holds.refetch()} /> : null}
          {page ? <Active page={page} retention={retention.data} /> : null}
        </>
      ) : null}
    </Section>
  );
}
