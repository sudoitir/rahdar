import { useCallback, useMemo, useState, useRef } from 'react';
import { Code, Select, Stack, Switch, Text, TextInput } from '@mantine/core';
import { IconLink } from '@tabler/icons-react';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';
import { useDebouncedValue } from '@mantine/hooks';

import { useCluster } from '../clusters/index.ts';
import { useEvent, useEvents, type BrokerEventView } from './api.ts';
import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { absoluteHref, clusterHref } from '../../kernel/routing/href.ts';
import { useClusterStream } from '../../kernel/stream/useClusterStream.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { DataTable, focusList } from '../../ui/table/index.ts';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { ReplicaLagNotice } from '../../ui/ReplicaLagNotice.tsx';
import { Section } from '../../ui/Section.tsx';
import { Split } from '../../ui/Split.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import styles from './EventsView.module.css';
import { eventColumns, occurredAt, subjectOf, summaryOf } from './columns.ts';
import { TimeControl } from '../../kernel/time/TimeControl.tsx';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useTimeWindow } from '../../kernel/time/useTimeWindow.ts';
import { carryWindow, type TimeWindow } from '../../kernel/time/window.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';
import { formatNumber } from '../../ui/number.ts';
import { withHeld } from '../../ui/selectData.ts';

const LIVE_BUFFER_MAX = 500;

const PAGE_SIZE = 100;

const LIST = 'Broker events';

const eventKey = (e: BrokerEventView) => String(e.seq);

/** The broker SDK's standard event types; a broker's own types are namespaced, and filtered by typing them. */
const TYPES = [
  { value: 'openbroker.resource.created', label: 'Resource created' },
  { value: 'openbroker.resource.deleted', label: 'Resource deleted' },
  { value: 'openbroker.consumer.attached', label: 'Consumer attached' },
  { value: 'openbroker.consumer.detached', label: 'Consumer detached' },
  { value: 'openbroker.consumer.slow', label: 'Consumer slow' },
  { value: 'openbroker.client.connected', label: 'Client connected' },
  { value: 'openbroker.client.disconnected', label: 'Client disconnected' },
  { value: 'openbroker.channel.opened', label: 'Channel opened' },
  { value: 'openbroker.channel.closed', label: 'Channel closed' },
  { value: 'openbroker.message.delivered', label: 'Messages delivered (summary)' },
  { value: 'openbroker.message.expired', label: 'Message expired' },
];

function CopyEventLink({ clusterId, seq }: Readonly<{ clusterId: string; seq: number }>) {
  const host = useActionHost();
  return (
    <ActionMenuItem
      label="Copy link"
      icon={<IconLink size="1rem" aria-hidden />}
      onSelect={() => host.copy(absoluteHref(clusterHref(clusterId, 'events', { event: seq })), 'link to the event')}
    />
  );
}

type EventsSearch = TimeWindow & {
  type?: string;
  destination?: string;
  event?: number;
  page?: number;
};

/**
 * The live feed: events pushed on the `events` topic, newest first, capped. The topic carries each
 * event itself — there is no resource behind it to refetch — so the frame goes straight into the buffer.
 */
function useLiveEvents(clusterId: string, live: boolean): BrokerEventView[] {
  const [buffer, setBuffer] = useState<BrokerEventView[]>([]);
  const onFrame = useCallback((topic: string, data: string) => {
    if (topic !== 'events') return;
    let e: BrokerEventView;
    try {
      e = JSON.parse(data) as BrokerEventView;
    } catch {
      return; // malformed frame — ignore
    }
    setBuffer((prev) => (prev.some((x) => x.seq === e.seq) ? prev : [e, ...prev].slice(0, LIVE_BUFFER_MAX)));
  }, []);
  useClusterStream(clusterId, live ? ['events'] : [], onFrame);
  return buffer;
}

/** Why the grid is empty: the filters, nodes that did not answer, or genuinely nothing recorded yet. */
function EventsEmpty({
  filtered,
  unreachable,
  onClearFilters,
}: Readonly<{ filtered: boolean; unreachable: string[]; onClearFilters: () => void }>) {
  if (filtered) {
    return (
      <EmptyState
        kind="filtered"
        title="No event matches these filters"
        description="Clear the filters to see every event."
        onClearFilters={onClearFilters}
      />
    );
  }
  if (unreachable.length > 0) {
    return (
      <EmptyState
        kind="unreachable"
        title={
          unreachable.length === 1
            ? `${unreachable[0]} could not be reached`
            : `${unreachable.length} nodes could not be reached`
        }
        description="Events from a node that does not answer are missing here."
        nodes={unreachable}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title="No broker events yet"
      description="The first appears as soon as a client connects or consumes."
    />
  );
}

/** The open event's detail, or the reason it cannot be shown (loading, gone, failed to load). */
function EventDetail({
  selected,
  offPage,
}: Readonly<{ selected: BrokerEventView | null; offPage: ReturnType<typeof useEvent> }>) {
  if (!selected) {
    if (offPage.isPending) return <LoadingState label="Loading the event" blockSize="12rem" />;
    if (offPage.error?.status === 404) {
      return (
        <EmptyState
          kind="empty"
          title="This event no longer exists"
          description="Broker events are kept for a limited time, so retention may have removed it, or the link names an event of another cluster."
        />
      );
    }
    if (offPage.isError) return <ErrorState error={offPage.error} onRetry={() => void offPage.refetch()} />;
    return null;
  }
  const hasProps = selected.props && Object.keys(selected.props).length > 0;
  return (
    <Stack gap="lg">
      <DescriptionList
        label="Event"
        aligned
        items={[
          { term: 'Time', value: occurredAt(selected) },
          { term: 'Destination', value: selected.destination ?? 'no destination' },
          { term: 'Subject', value: subjectOf(selected) },
          ...(summaryOf(selected) ? [{ term: 'What happened', value: summaryOf(selected) }] : []),
          { term: 'Remote address', value: selected.remoteAddress ?? '—' },
        ]}
      />
      <Section headingLevel={3} title="Properties">
        {hasProps ? (
          <Code block className={styles.props} tabIndex={0} role="region" aria-label="Event properties">
            {JSON.stringify(selected.props, null, 2)}
          </Code>
        ) : (
          <Text size="sm" c="dimmed">
            This notification carried no properties.
          </Text>
        )}
      </Section>
    </Stack>
  );
}

/** The live buffer merged over the fetched history, newest first, de-duplicated on seq. */
function mergeLive(history: BrokerEventView[], buffer: BrokerEventView[], showLive: boolean): BrokerEventView[] {
  if (!showLive || buffer.length === 0) return history;
  const seen = new Set(buffer.map((e) => e.seq));
  return [...buffer, ...history.filter((e) => !seen.has(e.seq))];
}

/** The events screen: this cluster's activemq.notifications history, newest first. */
export function EventsView() {
  // `/` focuses this view's filter (ADR-0109).
  const filterRef = useRef<HTMLInputElement>(null);
  useFilterShortcut(filterRef);
  // Absolute timestamps here read the display zone from module state, so this
  // subscribes the view to a zone change (`app/timezone.ts`).
  const zone = useDisplayZone();
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as EventsSearch;
  const navigate = useNavigate();

  const cluster = useCluster(clusterId);

  const [destination, setDestination] = useState(search.destination ?? '');
  const [debouncedDestination] = useDebouncedValue(destination, 250);
  const page = search.page ?? 1;

  const time = useTimeWindow();
  // A window that has ended takes no new events.
  const ended = !time.live && time.to !== undefined;
  const [live, setLive] = useState(true);
  const buffer = useLiveEvents(clusterId, live && !ended);

  const setParam = (patch: Record<string, unknown>) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, ...patch, page: undefined }),
    });

  const query = useEvents(clusterId, {
    type: search.type,
    destination: debouncedDestination || undefined,
    from: time.from,
    to: time.live ? undefined : time.to,
    page,
    size: PAGE_SIZE,
  });

  // The open event is a destination, not a copy: held in the URL as its id and looked up in the rows
  // each render. A shared link can name an event that is not on the loaded page; it is fetched by
  // id then, rather than the link silently opening nothing.
  const setOpen = (seq: number | undefined, replace = false) =>
    navigate({
      to: '.',
      replace,
      search: (prev: Record<string, unknown>) => ({ ...prev, event: seq }),
    });
  const close = () => {
    focusList(LIST);
    void setOpen(undefined);
  };

  const total = query.data?.count ?? 0;
  const dropped = query.data?.dropped ?? 0;

  // On page 1 with no filter, merge the live buffer over the fetched history.
  const historyData = query.data?.data;
  const rows = useMemo(
    () => mergeLive(historyData ?? [], buffer, page === 1 && !search.type && !debouncedDestination && !ended),
    [buffer, historyData, page, search.type, debouncedDestination, ended],
  );

  // A live feed prepends rows, which moves the content under a reader who has scrolled away from the
  // top. Until they return, the grid keeps the rows it had; a new filter or page starts afresh.
  const holdKey = [page, search.type, debouncedDestination, search.range, search.from, search.to].join('|');
  const [held, setHeld] = useState<{ key: string; rows: BrokerEventView[] } | null>(null);
  const shown = held?.key === holdKey ? held.rows : rows;
  const remote = shown.some((e) => e.remoteAddress);
  const summary = shown.some((e) => summaryOf(e) !== null);
  const columns = useMemo(() => eventColumns(zone, { remote, summary }), [zone, remote, summary]);
  const onAtTopChange = (atTop: boolean) =>
    setHeld((prev) => {
      if (atTop) return null;
      return prev?.key === holdKey ? prev : { key: holdKey, rows };
    });

  const unreachable = (cluster.data?.topology.nodes ?? [])
    .flatMap((n) => n.endpoints)
    .filter((e) => e.lastError)
    .map((e) => e.name);
  const filtered = Boolean(search.type || debouncedDestination || time.window);
  const clearFilters = () => {
    setDestination('');
    carryWindow(undefined);
    void setParam({ type: undefined, destination: undefined, range: undefined, from: undefined, to: undefined });
  };

  const onPage = rows.find((e) => e.seq === search.event);
  const offPage = useEvent(clusterId, !onPage ? search.event : undefined);
  const selected = onPage ?? offPage.data ?? null;

  return (
    <Page fill>
      <PageHeader
        title="Events"
        description="Broker notifications, newest first, kept for a limited time."
        actions={
          ended ? null : <Switch label="Live" checked={live} onChange={(e) => setLive(e.currentTarget.checked)} />
        }
      />

      <Toolbar
        label="Event filters"
        start={
          <>
            <Select
              label="Filter by type"
              placeholder="Any type"
              size="xs"
              w="13.75rem"
              clearable
              searchable
              value={search.type ?? null}
              onChange={(v) => setParam({ type: v || undefined })}
              data={withHeld(TYPES, search.type)}
            />
            <TextInput
              ref={filterRef}
              label="Filter by destination"
              placeholder="Destination name"
              value={destination}
              onChange={(e) => setDestination(e.currentTarget.value)}
              onBlur={() => setParam({ destination: debouncedDestination || undefined })}
              size="xs"
              w="13.75rem"
            />
            <TimeControl shown={time} anyTime label="Time" />
          </>
        }
      />

      <ReplicaLagNotice mayLag={query.data?.mayLag} />

      <Split
        detailLabel="The open event"
        onClose={close}
        detail={
          search.event === undefined ? null : (
            <>
              <DetailHead title={selected?.type ?? 'Event'} closeLabel="Close the event" onClose={close} />
              <EventDetail selected={selected} offPage={offPage} />
            </>
          )
        }
        list={
          <DataTable
            label={LIST}
            openKey={selected ? eventKey(selected) : undefined}
            storageKey="events"
            height="fill"
            columns={columns}
            data={shown}
            rowKey={eventKey}
            paged={total > shown.length}
            cellFilters={{
              type: ({ type }) =>
                type === search.type ? undefined : { label: type, apply: () => void setParam({ type }) },
              destination: ({ destination: name }) =>
                name && name !== search.destination
                  ? {
                      label: name,
                      apply: () => {
                        setDestination(name);
                        void setParam({ destination: name });
                      },
                    }
                  : undefined,
            }}
            loading={query.isPending}
            error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
            onRowClick={(e) => void setOpen(e.seq)}
            onFollow={(e) => void setOpen(e.seq, true)}
            onAtTopChange={onAtTopChange}
            toolbar={{
              // Beside the pager, so a notice that arrives with the data does not push the grid down.
              start:
                dropped > 0 ? (
                  <>
                    <StatusBadge tone="warning">Some events were dropped</StatusBadge>
                    <Text size="xs">
                      {formatNumber(dropped)} notification{dropped === 1 ? '' : 's'} arrived faster than the write
                      buffer could be flushed. Raise <code>events.buffer-size</code> in settings if this persists.
                    </Text>
                  </>
                ) : null,
              end: (
                <Pager
                  page={page}
                  pageSize={PAGE_SIZE}
                  total={total}
                  onChange={(next) =>
                    navigate({
                      to: '.',
                      search: (p: Record<string, unknown>) => ({ ...p, page: next > 1 ? next : undefined }),
                    })
                  }
                  label="events"
                />
              ),
            }}
            rowMenu={{
              label: (e) => `${e.type} at ${occurredAt(e)}`,
              render: (e) => <CopyEventLink clusterId={clusterId} seq={e.seq} />,
            }}
            empty={<EventsEmpty filtered={filtered} unreachable={unreachable} onClearFilters={clearFilters} />}
          />
        }
      />
    </Page>
  );
}
