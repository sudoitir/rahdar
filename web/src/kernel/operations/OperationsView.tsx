import { Anchor, Button, Group, Select, Tabs } from '@mantine/core';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { operationPath } from '../../ui/held.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { TabsRow } from '../../ui/TabsRow.tsx';
import { useGateStatus } from '../approvals/api.ts';
import { ApproverQuorumNotice } from '../approvals/ApproverQuorumNotice.tsx';
import { WaitingRequests } from '../approvals/WaitingRequests.tsx';
import views from '../shell/Views.module.css';
import { absoluteLabel } from '../time/time.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { useOperations, type Operation, type OperationScope, type OperationShow } from './api.ts';
import { operationsSearch, SHOW, type OperationsSearch } from './search.ts';
import { STATE, whereFrom, who } from './words.ts';

/**
 * Every change made through the product, whoever made it and from wherever, with how it ended. The open tab and the
 * filter are in the URL. Requests waiting for the viewer's decision have a tab while approvals are on.
 */
export function OperationsView() {
  const { tab, show } = operationsSearch(useSearch({ strict: false }));
  const navigate = useNavigate();
  const gate = useGateStatus();
  const go = (next: OperationsSearch) => void navigate({ to: '/operations', search: next } as never);

  return (
    <div className={views.page}>
      <Page>
        <PageHeader title="Operations" description="Every change, who made it and how it ended." />
        <ApproverQuorumNotice />
        <Tabs
          value={tab ?? 'all'}
          onChange={(next) => go(next === 'mine' || next === 'waiting' ? { tab: next } : {})}
          keepMounted={false}
        >
          <TabsRow>
            <Tabs.Tab value="all">All</Tabs.Tab>
            <Tabs.Tab value="mine">Mine</Tabs.Tab>
            {gate.data?.armed || tab === 'waiting' ? <Tabs.Tab value="waiting">Waiting for me</Tabs.Tab> : null}
          </TabsRow>
          <Tabs.Panel value="all" pt="var(--as-space-controls)">
            <OperationList scope="ALL" show={show} onShow={(next) => go({ show: next })} />
          </Tabs.Panel>
          <Tabs.Panel value="mine" pt="var(--as-space-controls)">
            <OperationList scope="MINE" show={show} onShow={(next) => go({ tab: 'mine', show: next })} />
          </Tabs.Panel>
          <Tabs.Panel value="waiting" pt="var(--as-space-controls)">
            <WaitingRequests />
          </Tabs.Panel>
        </Tabs>
      </Page>
    </div>
  );
}

function columns(mine: boolean): Column<Operation>[] {
  const all: Column<Operation>[] = [
    {
      id: 'summary',
      header: 'Change',
      accessor: (o) => o.summary,
      cell: (o) => (
        <Anchor component={Link} to={operationPath(o.id)} size="sm">
          {o.summary}
        </Anchor>
      ),
      kind: 'text',
      priority: 'essential',
      max: 64,
      wrap: true,
    },
    {
      id: 'state',
      header: 'State',
      accessor: (o) => STATE[o.state].word,
      cell: (o) => <StatusBadge tone={STATE[o.state].tone}>{STATE[o.state].word}</StatusBadge>,
      kind: 'status',
      priority: 'essential',
      badge: true,
    },
    {
      id: 'who',
      header: 'By',
      accessor: (o) => who(o, branding.productName),
      kind: 'identifier',
      priority: 'high',
      min: 10,
      max: 32,
    },
    { id: 'from', header: 'From', accessor: (o) => whereFrom(o), kind: 'text', priority: 'low', max: 32 },
    { id: 'askedAt', header: 'When', accessor: (o) => absoluteLabel(o.askedAt), kind: 'time', priority: 'high' },
  ];
  return mine ? all.filter((column) => column.id !== 'who') : all;
}

function OperationList({
  scope,
  show,
  onShow,
}: Readonly<{ scope: OperationScope; show?: OperationShow; onShow: (show?: OperationShow) => void }>) {
  const list = useOperations(scope, show);
  useDisplayZone();
  const rows = list.data?.pages.flatMap((page) => page.data) ?? [];
  const mine = scope === 'MINE';
  const empty = show ? (
    <EmptyState kind="filtered" title="No operation matches" onClearFilters={() => onShow(undefined)} />
  ) : (
    <EmptyState
      kind="empty"
      title={mine ? 'You have made no changes yet' : 'No changes yet'}
      description="Purges, moves, resets, and access or settings changes appear here."
    />
  );
  return (
    <>
      <DataTable
        variant="static"
        label={mine ? 'Your operations' : 'Operations'}
        columns={columns(mine)}
        data={rows}
        rowKey={(o) => o.id}
        storageKey={`operations.${scope.toLowerCase()}`}
        loading={list.isPending}
        error={list.isError ? <ErrorState error={list.error} onRetry={() => void list.refetch()} /> : undefined}
        empty={empty}
        toolbar={{
          // In the tabs' row, with Columns: one row of controls above the table.
          end: (
            <Select
              aria-label="Show"
              placeholder="Any state"
              data={SHOW}
              value={show ?? null}
              onChange={(next) => onShow((next as OperationShow | null) ?? undefined)}
              clearable
              w="11rem"
            />
          ),
        }}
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
