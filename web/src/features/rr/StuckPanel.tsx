import { useMemo } from 'react';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Section } from '../../ui/Section.tsx';
import { useRrFlows } from './api.ts';
import { FlowsTable } from './FlowsTable.tsx';
import { STUCK_STATES } from './rrState.ts';
import { formatNumber } from '../../ui/number.ts';

/** How many are stuck, in words; a failed read says the count is unknown, never zero. */
function stuckWords(pending: boolean, failed: boolean, count: number): string {
  if (pending) return 'Reading the flows…';
  if (failed) return 'The flows could not be read, so how many are stuck is not known.';
  return `${formatNumber(count)} flow${count === 1 ? '' : 's'} timed out, orphaned, or dropped — oldest first.`;
}

/**
 * The panel an operator opens at 3am: awaiting-reply flows past half their
 * deadline, plus every terminal non-completed state, oldest first. One query
 * over every flow, filtered client-side — simpler than one hook per state and
 * the flow volume this screen deals with is small by construction (Phase 5
 * traces a handful of declared destinations, not a whole broker's traffic).
 */
export function StuckPanel({
  clusterId,
  onSelect,
}: Readonly<{ clusterId: string; onSelect: (flowId: string) => void }>) {
  const query = useRrFlows(clusterId, { size: 500 });

  const stuck = useMemo(
    () =>
      (query.data?.data ?? [])
        .filter((f) => (STUCK_STATES as readonly string[]).includes(f.state))
        .sort((a, b) => new Date(a.requestedAt).getTime() - new Date(b.requestedAt).getTime()),
    [query.data],
  );

  return (
    <Section
      title="Stuck flows"
      // Always one sentence, so the table below does not move when the count arrives.
      description={<span role="status">{stuckWords(query.isPending, query.isError, stuck.length)}</span>}
    >
      <FlowsTable
        label="Stuck flows"
        storageKey="rr.stuck"
        flows={stuck}
        loading={query.isPending}
        error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
        empty={
          <EmptyState
            kind="empty"
            title="No flow is stuck"
            description="No traced request has timed out, been orphaned or been dropped."
          />
        }
        onSelect={onSelect}
      />
    </Section>
  );
}
