import { useMemo, useState } from 'react';
import { Button, Select, Text, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useGroups } from './api.ts';
import { groupColumns } from './groupColumns.tsx';
import type { GroupsSearch } from './search.ts';
import { GROUP_STATES, GROUP_TYPES, typeWords } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

/**
 * The consumer groups of a Kafka cluster: type, state, members and lag, read a page at a time by cursor.
 * The filter lives in the address. A lag that is an estimate or could not be read says so beside the figure.
 */
export function GroupsView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as GroupsSearch;
  const navigate = useNavigate();
  const [q, setQ] = useState(search.q ?? '');
  const groups = useGroups(clusterId, search);
  const columns = useMemo(() => groupColumns(clusterId), [clusterId]);

  const write = (patch: GroupsSearch) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });
  const writeQ = useDebouncedCallback((value: string) => write({ q: value || undefined }), 250);
  const filtered = Boolean(search.q || search.type || search.state);
  const clear = () => {
    writeQ.cancel();
    setQ('');
    write({ q: undefined, type: undefined, state: undefined });
  };

  const rows = groups.data?.pages.flatMap((p) => p.data) ?? [];
  return (
    <Page fill>
      <PageHeader title="Consumer groups" description="The state, members and lag of every group." />
      <Toolbar
        label="Group filters"
        start={
          <>
            <TextInput
              label="Filter groups"
              placeholder="Group name"
              size="xs"
              w="17.5rem"
              value={q}
              onChange={(e) => {
                setQ(e.currentTarget.value);
                writeQ(e.currentTarget.value);
              }}
            />
            <Select
              label="Type"
              placeholder="Any type"
              size="xs"
              w="9rem"
              clearable
              data={GROUP_TYPES.map((t) => ({ value: t, label: typeWords(t) }))}
              value={search.type ?? null}
              onChange={(v) => write({ type: v ?? undefined })}
            />
            <Select
              label="State"
              placeholder="Any state"
              size="xs"
              w="9rem"
              clearable
              data={GROUP_STATES.map((s) => ({ value: s, label: typeWords(s) }))}
              value={search.state ?? null}
              onChange={(v) => write({ state: v ?? undefined })}
            />
          </>
        }
        end={
          groups.hasNextPage ? (
            <Button
              size="xs"
              variant="default"
              loading={groups.isFetchingNextPage}
              onClick={() => void groups.fetchNextPage()}
            >
              Load more groups
            </Button>
          ) : (
            <Text size="xs" c="dimmed">
              {rows.length === 1 ? '1 group' : `${formatNumber(rows.length)} groups`}
            </Text>
          )
        }
      />
      <DataTable
        label="Consumer groups"
        storageKey="kafka.groups"
        height="fill"
        columns={columns}
        data={rows}
        rowKey={(g) => g.id}
        loading={groups.isPending}
        error={groups.isError ? <ErrorState error={groups.error} onRetry={() => void groups.refetch()} /> : undefined}
        empty={
          filtered ? (
            <EmptyState
              kind="filtered"
              title="No group matches this filter"
              description="Clear it to see every group."
              onClearFilters={clear}
            />
          ) : (
            <EmptyState
              kind="empty"
              title="No consumer groups yet"
              description="One appears once a consumer with a group id joins or commits an offset."
            />
          )
        }
      />
    </Page>
  );
}
