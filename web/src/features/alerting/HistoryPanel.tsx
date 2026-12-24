import { useMemo, useState } from 'react';

import { TimeControl } from '../../kernel/time/TimeControl.tsx';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useTimeWindow } from '../../kernel/time/useTimeWindow.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { ReplicaLagNotice } from '../../ui/ReplicaLagNotice.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useAlertHistory, type AlertFiringView } from './api.ts';
import { historyColumns } from './columns.ts';

const PAGE_SIZE = 50;

const rowKey = (f: AlertFiringView) => String(f.seq);

/** Every past firing and resolution for this cluster, newest first (alerting spec). */
export function HistoryPanel({ clusterId }: Readonly<{ clusterId: string }>) {
  // Absolute timestamps here read the display zone from module state, so this
  // subscribes the view to a zone change (`app/timezone.ts`).
  const zone = useDisplayZone();
  const columns = useMemo(() => historyColumns(zone), [zone]);
  const [page, setPage] = useState(1);
  const time = useTimeWindow();
  const history = useAlertHistory(clusterId, page, PAGE_SIZE, { from: time.from, to: time.live ? undefined : time.to });
  const choose: typeof time.choose = (next) => {
    setPage(1);
    time.choose(next);
  };

  return (
    <>
      <ReplicaLagNotice mayLag={history.data?.mayLag} />
      <DataTable
        variant="static"
        label="Alert history"
        storageKey="alerting.history"
        columns={columns}
        data={history.data?.data ?? []}
        rowKey={rowKey}
        loading={history.isPending}
        error={
          history.isError ? <ErrorState error={history.error} onRetry={() => void history.refetch()} /> : undefined
        }
        toolbar={{
          start: <TimeControl shown={{ ...time, choose }} anyTime />,
          end: history.data ? (
            <Pager
              page={page}
              pageSize={PAGE_SIZE}
              total={history.data.count ?? 0}
              onChange={setPage}
              label="firings"
            />
          ) : undefined,
        }}
        empty={
          time.window ? (
            <EmptyState
              kind="filtered"
              title="Nothing was firing then"
              description="Look at another time, or at any."
              onClearFilters={() => choose(undefined)}
            />
          ) : (
            <EmptyState
              kind="empty"
              title="No firings recorded yet"
              description="A firing is recorded here when a rule on this cluster fires, and when it resolves."
            />
          )
        }
      />
    </>
  );
}
