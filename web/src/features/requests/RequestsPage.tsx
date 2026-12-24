import { useEffect } from 'react';
import { Button, SegmentedControl } from '@mantine/core';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { absoluteLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Split } from '../../ui/Split.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable, focusList, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import { useClusters } from '../clusters/index.ts';
import { useRequest, useRequests, type RequestView } from './api.ts';
import { AskDialog } from './AskDialog.tsx';
import { RequestPane } from './RequestPane.tsx';
import type { RequestsSearch } from './search.ts';
import { stateOf, wantsOf } from './state.ts';

const PAGE_SIZE = 50;

const LIST = 'Requests';

/** The search without the dialog. */
const NOT_ASKING: RequestsSearch = { ask: undefined, kind: undefined, access: undefined, name: undefined };

const COLUMNS: Column<RequestView>[] = [
  {
    id: 'name',
    header: 'Name',
    accessor: (r) => r.name,
    cell: (r) => (
      <Link
        to="."
        search={(prev: object) => ({ ...prev, open: r.id }) as never}
        className={`${linkClasses.link} ${linkClasses.quiet}`}
      >
        <MiddleTruncate text={r.name} />
      </Link>
    ),
    kind: 'identifier',
    priority: 'essential',
  },
  { id: 'wants', groupable: true, header: 'Request', accessor: wantsOf, kind: 'status', priority: 'essential' },
  { id: 'kind', groupable: true, header: 'Kind', accessor: (r) => r.kindLabel, kind: 'status', priority: 'high' },
  {
    id: 'cluster',
    groupable: true,
    header: 'Cluster',
    accessor: (r) => r.cluster.name,
    kind: 'identifier',
    priority: 'essential',
  },
  { id: 'reason', header: 'What it is for', accessor: (r) => r.reason, kind: 'text', priority: 'high' },
  { id: 'by', header: 'Asked by', accessor: (r) => (r.mine ? 'You' : r.requestedBy), kind: 'text', priority: 'high' },
  { id: 'at', header: 'Asked', accessor: (r) => absoluteLabel(r.requestedAt), kind: 'time', priority: 'high' },
  {
    id: 'state',
    groupable: true,
    header: 'State',
    accessor: (r) => stateOf(r).words,
    cell: (r) => <StatusBadge tone={stateOf(r).tone}>{stateOf(r).words}</StatusBadge>,
    kind: 'status',
    badge: true,
    priority: 'essential',
  },
];

function OpenedRequest({ id, onClose }: Readonly<{ id: number; onClose: () => void }>) {
  const query = useRequest(id);
  // Gone, or no longer theirs: what was read before must not be acted on.
  if (query.data && query.error?.status !== 404) return <RequestPane request={query.data} onClose={onClose} />;
  return (
    <>
      <DetailHead title={`Request ${id}`} closeLabel="Close the request" onClose={onClose} />
      {query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : null}
    </>
  );
}

/** Requests for topics and queues: the reader's own, and those they may answer. */
export function RequestsPage() {
  useDisplayZone();
  const search = useSearch({ strict: false }) as RequestsSearch;
  const navigate = useNavigate();
  const clusters = useClusters();
  const page = search.page ?? 1;
  const query = useRequests(!search.closed, page, PAGE_SIZE);
  const write = (patch: RequestsSearch) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });
  const rows = query.data?.data ?? [];
  const show = (open: number | undefined, replace = false) =>
    void navigate({ to: '.', replace, search: (prev: Record<string, unknown>) => ({ ...prev, open }) });
  const close = () => {
    focusList(LIST);
    show(undefined);
  };
  // The last one of a page was closed: the list starts over rather than claim that nothing waits.
  const past = page > 1 && !query.isPlaceholderData && rows.length === 0 && (query.data?.count ?? 0) > 0;
  useEffect(() => {
    if (past) void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, page: undefined }) });
  }, [past, navigate]);

  return (
    <Page fill>
      <PageHeader title="Requests" description="Topics and queues people asked for, and yours." />
      <Toolbar
        label="Requests"
        start={
          <SegmentedControl
            aria-label="Show"
            value={search.closed ? 'closed' : 'open'}
            onChange={(v) => write({ closed: v === 'closed' ? true : undefined, page: undefined })}
            data={[
              { value: 'open', label: 'Waiting' },
              { value: 'closed', label: 'Closed' },
            ]}
          />
        }
        primary={
          <Button size="xs" disabled={!clusters.data?.length} onClick={() => write({ ask: '' })}>
            New request
          </Button>
        }
      />
      <Split
        detailLabel="The open request"
        onClose={close}
        detail={search.open ? <OpenedRequest key={search.open} id={search.open} onClose={close} /> : null}
        list={
          <DataTable
            label={LIST}
            openKey={search.open ? String(search.open) : undefined}
            onRowClick={(r) => show(r.id)}
            onFollow={(r) => show(r.id, true)}
            storageKey="requests"
            paged={(query.data?.count ?? 0) > rows.length}
            height="fill"
            columns={COLUMNS}
            data={rows}
            rowKey={(r) => String(r.id)}
            loading={query.isPending}
            error={
              query.isError && !query.data ? (
                <ErrorState error={query.error} onRetry={() => void query.refetch()} />
              ) : undefined
            }
            toolbar={{
              end: query.data ? (
                <Pager
                  page={page}
                  pageSize={PAGE_SIZE}
                  total={query.data.count ?? 0}
                  onChange={(next) => write({ page: next > 1 ? next : undefined })}
                  label="requests"
                />
              ) : undefined,
            }}
            empty={
              <EmptyState
                kind="empty"
                title={search.closed ? 'Nothing closed yet' : 'Nothing is waiting'}
                description="Ask for a new topic or queue, or for access to one. Its owners are told."
              />
            }
          />
        }
      />
      {search.ask !== undefined && clusters.data ? (
        <AskDialog
          clusters={clusters.data}
          clusterId={search.ask}
          kind={search.kind}
          access={search.access}
          name={search.name}
          onClose={() => write(NOT_ASKING)}
          onSent={(sent) => write({ ...NOT_ASKING, closed: undefined, page: undefined, open: sent.id })}
        />
      ) : null}
    </Page>
  );
}
