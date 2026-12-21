import { Button, Group } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { useHeldList } from './api.ts';
import { requestColumns } from './columns.tsx';

/** The requests waiting for the signed-in user's decision, each linked to the page it is decided on. */
export function WaitingRequests() {
  const list = useHeldList('DECIDABLE');
  useDisplayZone();
  const rows = list.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <DataTable
        variant="static"
        label="Requests waiting for your decision"
        columns={requestColumns()}
        data={rows}
        rowKey={(r) => r.id}
        storageKey="approvals.waiting"
        loading={list.isPending}
        error={list.isError ? <ErrorState error={list.error} onRetry={() => void list.refetch()} /> : undefined}
        empty={
          <EmptyState
            kind="empty"
            title="Nothing waits for your decision"
            description="A change that needs your approval appears here and in your inbox."
          />
        }
      />
      {list.hasNextPage ? (
        <Group justify="center" mt="sm">
          <Button
            variant="default"
            size="xs"
            loading={list.isFetchingNextPage}
            onClick={() => void list.fetchNextPage()}
          >
            Load more
          </Button>
        </Group>
      ) : null}
    </>
  );
}
