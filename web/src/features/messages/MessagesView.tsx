import { useEffect, useMemo, useState, useRef, type Dispatch, type ReactNode, type SetStateAction } from 'react';
import { Button, Select, Switch, TextInput } from '@mantine/core';
import { Split } from '../../ui/Split.tsx';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { useCluster, useRoleIds } from '../clusters/index.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { FeatureRefusedNotice } from '../../kernel/shell/FeatureRefusedNotice.tsx';
import { FeatureUnavailable } from '../../kernel/shell/FeatureUnavailable.tsx';
import { featureStatus, useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { kindOf, nameOf, refOf, subscriptionRefWords } from '../../kernel/api/resourceId.ts';
import { verbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { ApiError } from '../../kernel/api/request.ts';
import { count } from '../../kernel/lanes/readings.ts';
import { useMessages, type MessagePageView, type MessageSummaryView, type ScanView } from './api.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { DataTable, focusList } from '../../ui/table/index.ts';
import { recordColumns } from './recordColumns.tsx';
import { sharedFields } from './recordFields.ts';
import { ListFoot, type Step } from './ListFoot.tsx';
import { RecordElsewhere, RecordPane } from './RecordPane.tsx';
import records from './Records.module.css';
import { TopicGroups } from './TopicGroups.tsx';
import { ActionsMenu, MenuSection } from './ActionsMenu.tsx';
import { ExportItems } from './ExportMenu.tsx';
import { fromRow } from './exportPage.ts';
import { BrowseWindowNotice } from './BrowseWindowNotice.tsx';
import { FollowStatus } from './FollowStatus.tsx';
import { useLogTail } from './useLogTail.ts';
import {
  browseOf,
  LOG_FILTER_HELP,
  logSteps,
  messageQuery,
  orderLogRecords,
  scanRange,
  scanSummary,
  type PartitionBrowse,
} from './partitionBrowse.ts';
import { PartitionControls, PartitionNotices } from './PartitionControls.tsx';
import { useMessageGate } from './gates.ts';
import { MessageDetailPanel } from './MessageDetailPanel.tsx';
import { MessageActions, SelectorItem } from './MessageActions.tsx';
import { PurgeSubscription } from './PurgeSubscription.tsx';
import { useSubscription, useUrlFilter } from '../resources/index.ts';
import { searchLocation } from '../sql/index.ts';
import { ProduceRecord } from './ProduceRecord.tsx';
import { SendMessage } from './SendMessage.tsx';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import type { MessageSelection } from '../../kernel/slots.ts';
import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { useTitlePart } from '../../kernel/shell/pageTitle.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';
import classes from './MessagesView.module.css';
import { formatNumber } from '../../ui/number.ts';

const PAGE_SIZE = 200;
/** The smaller pages offered when the broker's answer was cut short at its byte budget, so no message is skipped. */
const SMALLER = [100, 50, 20, 10, 5, 1];
const NO_ROWS: MessageSummaryView[] = [];

/** The kind of a RabbitMQ stream: an append-only log read by offset. */
const STREAM_KIND = 'rabbitmq.stream';

/** The list's name, which is how the focus finds it again. */
const LIST = 'Messages';

/** A record the list does not hold, by where the address says it lies. */
function elsewhereWords(key: string, partitioned: boolean): string {
  const [at] = partitioned ? recordsOf([key]) : [];
  return at ? `Partition ${at.partition}, offset ${formatNumber(at.offset)}` : key;
}

/** An offset repeats across partitions, so a merged row is named by both. A queue has only its position. */
const messageKey = (m: MessageSummaryView) => (m.partition == null ? m.position : `${m.partition}:${m.position}`);

/** "12 messages", or why the total is not known. */
function countLabel(page: { count?: number | null; countUnavailable?: string | null }): string {
  if (page.count == null) return `total unavailable — ${page.countUnavailable ?? 'the broker did not report it'}`;
  return `${count(page.count)} message${page.count === 1 ? '' : 's'}`;
}

/** Picked rows win; otherwise the selector in force, otherwise the whole subscription. */
function selectionOf(pickedIds: string[], filter: string | undefined): MessageSelection {
  if (pickedIds.length > 0) return { kind: 'ids', ids: pickedIds };
  return filter ? { kind: 'filter', filter } : { kind: 'all' };
}

/** The picked rows of a partitioned log as records: a merged row's key is `partition:offset`, which no number can hold. */
function recordsOf(keys: Iterable<string>): { partition: number; offset: number }[] {
  return [...keys].flatMap((key) => {
    const match = /^(\d+):(\d+)$/.exec(key);
    return match ? [{ partition: Number(match[1]), offset: Number(match[2]) }] : [];
  });
}

function selectionTotalOf(selection: MessageSelection, total: number | null | undefined): number | null {
  if (selection.kind === 'ids') return selection.ids.length;
  return selection.kind === 'all' ? (total ?? null) : null;
}

/** Why the grid is empty: the selector, nodes that did not answer, or genuinely nothing in the subscription. */
function MessagesEmpty({
  filtered,
  unreachable,
  onClearSelector,
  partitioned,
  singleLog,
  allPartitions,
  scan,
  filterProblem,
  past,
}: Readonly<{
  /** The page of a queue is past its end: how many messages there are, and the way to the first of them. */
  past?: { count: number | null | undefined; onFirst: () => void };
  filtered: boolean;
  /** What a filtered log page read, when it was filtered. */
  scan: ScanView | null | undefined;
  /** The filter was refused, and the field says why. */
  filterProblem: boolean;
  unreachable: string[];
  onClearSelector: () => void;
  partitioned: boolean;
  singleLog: boolean;
  /** The browse reads every partition, so an empty page is not one partition's. */
  allPartitions: boolean;
}>) {
  if (filterProblem) {
    return (
      <EmptyState
        kind="empty"
        title="The filter was not applied"
        description="Fix the filter above, or clear it, to list records."
      />
    );
  }
  if (past) {
    return (
      <EmptyState
        kind="empty"
        title="Nothing on this page any more"
        description={
          past.count == null
            ? 'Messages were consumed since. Earlier pages may still hold some.'
            : `Messages were consumed since. ${count(past.count)} ${past.count === 1 ? 'is' : 'are'} left, on earlier pages.`
        }
        action={
          <Button size="xs" variant="default" onClick={past.onFirst}>
            Go to the first page
          </Button>
        }
      />
    );
  }
  if (filtered && scan && topicLogOf(partitioned, singleLog)) {
    return (
      <EmptyState
        kind="filtered"
        title="No record in the scanned range matched"
        description={`The filter read ${scanRange(scan)} and no record matched.${scan.exhausted ? ' That is the whole log.' : ' More may match further on, so widen the start or clear the filter.'}`}
        onClearFilters={onClearSelector}
      />
    );
  }
  if (singleLog && unreachable.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="No records from here"
        description="The stream has no record at or after the start you chose. Choose an earlier one."
      />
    );
  }
  if (partitioned && unreachable.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="No records from here"
        description={
          allPartitions
            ? 'No partition has a committed record at or after the start you chose. Choose an earlier one.'
            : 'This partition has no committed record at or after the start you chose. Choose an earlier one.'
        }
      />
    );
  }
  if (filtered) {
    return (
      <EmptyState
        kind="filtered"
        title="No message matches this selector"
        description="Clear the selector to see every message."
        onClearFilters={onClearSelector}
      />
    );
  }
  if (unreachable.length > 0) {
    return <EmptyState kind="unreachable" title="No messages could be listed" nodes={unreachable} />;
  }
  return <EmptyState kind="empty" title="This subscription has no messages" description="Send adds one." />;
}

/**
 * Whether this subscription is read as a partitioned log. The cluster's kind list is the authority
 * once it has loaded. Before that, a Kafka group on a topic is already known to be one, so the browse
 * controls are in the first paint instead of replacing the queue toolbar when the cluster arrives.
 */
export function isPartitionedLog(
  kind: string | undefined,
  kinds: readonly { id: string; partitioned?: boolean }[] | undefined,
): boolean {
  const listed = kind ? kinds?.find((item) => item.id === kind) : undefined;
  if (listed) return listed.partitioned === true;
  return kind === 'kafka.group-topic' || kind === 'rabbitmq.stream';
}

/** The kind a subscription is, from the cluster's kind list, when both are known. */
function kindOfSubscription(
  kind: string | undefined,
  kinds:
    | readonly { id: string; resourceClass: string; verbs: string[]; label: { singular: string; plural: string } }[]
    | undefined,
) {
  return kind ? kinds?.find((item) => item.id === kind) : undefined;
}

/**
 * Whether the subscription's log is one stream rather than the partitions of a topic: a partitioned kind of the
 * subscription class that is not a consumer group's position on a topic. It has no partition to choose.
 */
function isSingleLog(kind: { id: string; resourceClass: string } | undefined, partitioned: boolean): boolean {
  return partitioned && kind?.resourceClass === 'SUBSCRIPTION' && kind.id !== 'kafka.group-topic';
}

/** What kind of log a subscription is read as, from its kind and the cluster's kind list. */
function logShapeOf(
  kind: string,
  kinds: Parameters<typeof kindOfSubscription>[1],
): { partitioned: boolean; kindInfo: ReturnType<typeof kindOfSubscription>; singleLog: boolean } {
  const partitioned = isPartitionedLog(kind, kinds);
  const kindInfo = kindOfSubscription(kind, kinds);
  const singleLog = kindInfo ? isSingleLog(kindInfo, partitioned) : partitioned && kind !== 'kafka.group-topic';
  return { partitioned, kindInfo, singleLog };
}

/** Why a kind the system cannot browse is refused before anything is read: the driver's reason when it gave one. */
function browseRefusalOf(
  cluster: ReturnType<typeof useCluster>['data'],
  kindInfo: ReturnType<typeof kindOfSubscription>,
): string | undefined {
  if (!cluster?.system || !kindInfo || kindInfo.verbs.includes('browse')) return undefined;
  return (
    cluster.features.entries.find((f) => f.id === FEATURE.messagesBrowse)?.reason ||
    verbRefusal(cluster.system.name, kindInfo.label, 'browse')
  );
}

/** The set of picked rows, which the view empties when the node, the filter or the page changes (D10). */
function useRowSelection(): {
  selected: Set<string>;
  setSelected: Dispatch<SetStateAction<Set<string>>>;
  toggleRow: (key: string) => void;
  toggleAll: (keys: string[], allSelected: boolean) => void;
} {
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const toggleRow = (key: string) =>
    setSelected((s) => {
      const next = new Set(s);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  const toggleAll = (keys: string[], allSelected: boolean) =>
    setSelected((s) => {
      const next = new Set(s);
      keys.forEach((k) => (allSelected ? next.delete(k) : next.add(k)));
      return next;
    });
  return { selected, setSelected, toggleRow, toggleAll };
}

/** "3 records", "1 matching record", "200 newest records": what a page of a log lists, and no more than it read. */
function recordWords(page: MessagePageView, browse: PartitionBrowse, shown: number, filtered: boolean): string {
  // Only the first page read from the end holds the newest records, and only when nothing cut it short.
  const newest = browse.from === 'latest' && !browse.at && !filtered && !page.truncated;
  const what = [filtered && 'matching', newest && 'newest'].filter(Boolean).join(' ');
  return `${count(shown)} ${what ? `${what} ` : ''}${shown === 1 ? 'record' : 'records'}`;
}

/** What the rows are, beside the title: how many, from which end or part of the log or the queue, and what is left out. */
function pageWords(
  page: MessagePageView | undefined,
  browse: PartitionBrowse,
  filtered: boolean,
  partitioned: boolean,
  /** What a log that has no partitions is called, such as "Stream". */
  noun: string | undefined,
  endpoints: readonly { id: string; name: string }[],
): string {
  if (!page) return '';
  const shown = page.data.length;
  if (!partitioned) {
    const node = endpoints.find((endpoint) => endpoint.id === page.node)?.name ?? 'the live node';
    const match = filtered ? `${count(shown)} matching on this page, ` : '';
    return `${match}${countLabel(page)}, read from ${node}`;
  }
  const where = browse.partition == null ? '' : ` of partition ${browse.partition}`;
  const hidden = page.log?.uncommittedHidden === false ? '' : ', committed only';
  return `${noun ? `${noun}, ` : ''}${recordWords(page, browse, shown, filtered)}${where}${hidden}`;
}

/** The filter of the page: a selector the broker runs on a queue, a WHERE over the records of a topic. */
function selectorField(partitioned: boolean) {
  return partitioned
    ? { label: 'Filter (SQL WHERE)', placeholder: "key = 'a-1'", help: LOG_FILTER_HELP }
    : { label: 'Message selector', placeholder: "Selector, e.g. region = 'eu'", help: undefined };
}

/** How far the group the page was opened from has read the one partition shown; a stream and a merged page have none. */
function groupWords(singleLog: boolean, partition: number | null, log: MessagePageView['log']): string | null {
  if (singleLog || partition == null || !log) return null;
  if (log.subscriptionPosition == null) return 'How far the consumer group has read this partition is unavailable.';
  return `The consumer group has read partition ${log.partition ?? partition} up to offset ${count(log.subscriptionPosition)}.`;
}

/** What stands under the records of a log. */
function logFootWords(singleLog: boolean, browse: PartitionBrowse, page: MessagePageView): (string | null)[] {
  return [
    // Each partition goes on by itself, so the order holds for these records and not for the log.
    !singleLog && browse.partition == null && page.data.length > 1 ? 'In order of time on this page only' : null,
    groupWords(singleLog, browse.partition, page.log),
    page.truncated ? 'Cut short: the page reached its size limit' : null,
  ];
}

/** Where a page of a queue stands: "page 2 of 25", nothing when it is all there is. */
function queueFootWords(page: MessagePageView, number: number, size: number): (string | null)[] {
  const last = page.count == null ? null : Math.max(1, Math.ceil(page.count / size));
  let stands: string | null = `page ${number} · total unavailable`;
  if (last !== null && number > last) stands = `page ${number}, past the last of ${last}`;
  else if (last !== null) stands = last === 1 && number === 1 ? null : `page ${number} of ${last}`;
  return [
    stands,
    page.truncated ? `Cut short after ${count(page.data.length)} messages: the page reached its size limit` : null,
  ];
}

/** The node to browse, offered when more than one is manageable and the subscription is not a log. */
function NodePicker({
  endpoints,
  partitioned,
  value,
  onChange,
}: Readonly<{
  endpoints: readonly { id: string; name: string }[];
  partitioned: boolean;
  value: string | undefined;
  onChange: (node: string | null) => void;
}>) {
  if (endpoints.length <= 1 || partitioned) return null;
  return (
    <Select
      size="xs"
      w="11.25rem"
      aria-label="Node to browse"
      placeholder="Live node"
      clearable
      value={value ?? null}
      onChange={onChange}
      data={endpoints.map((e) => ({ value: e.id, label: e.name }))}
    />
  );
}

/** What other features add beside the selection, once the subscription's reference is known. */
function SelectionSlots({
  clusterId,
  subscription,
  node,
  selection,
  records,
  total,
  onClear,
  slots,
}: Readonly<{
  slots: ReturnType<typeof useClusterSlot<'messages.selection'>>;
  clusterId: string;
  subscription: ReturnType<typeof refOf> | undefined;
  node: string | undefined;
  selection: MessageSelection;
  records: { partition: number; offset: number }[] | undefined;
  total: number | null;
  onClear: () => void;
}>) {
  const host = useActionHost();
  if (!subscription) return null;
  return slots.map(({ id, Component }) => (
    <Component
      key={id}
      clusterId={clusterId}
      subscription={subscription}
      node={node}
      selection={selection}
      records={records}
      total={total}
      clear={onClear}
      host={host}
    />
  ));
}

function MessagesHeader({
  clusterId,
  subscriptionName,
  topic,
  what,
  sendGate,
  onSend,
  produce,
}: Readonly<{
  clusterId: string;
  subscriptionName: string;
  /** The topic, on a page that reads one: the group it was opened from is marked among its groups. */
  topic?: string;
  /** What is listed, in a few words. */
  what: ReactNode;
  /** `null` when the cluster cannot send messages: the control is not offered. */
  sendGate: GateVerdict | null;
  onSend: () => void;
  /** On a topic, Produce takes the place of Send, which a log refuses. */
  produce?: { gate: GateVerdict | null; onProduce: () => void };
}>) {
  const cluster = useCluster(clusterId);
  // Message search is offered only where the cluster can read messages; the page itself checks the permission.
  const searchable = useClusterFeature(clusterId, FEATURE.messagesBrowse).visible;
  return (
    <PageHeader
      parent={
        <Link to={`/clusters/${clusterId}/subscriptions`} className={classes.parent}>
          {cluster.data?.system?.id === 'kafka' ? 'Groups on topics' : 'Subscriptions'}
        </Link>
      }
      title={topic ?? subscriptionRefWords(subscriptionName)}
      meta={what}
      actions={
        <>
          {searchable && cluster.data ? (
            <Button
              size="xs"
              variant="default"
              component={Link}
              {...searchLocation(cluster.data.name, nameOf(subscriptionName))}
            >
              Search messages
            </Button>
          ) : null}
          {produce
            ? produce.gate && (
                <PermissionGate verdict={produce.gate} what="producing a record">
                  <Button size="xs" disabled={produce.gate.kind === 'blocked'} onClick={produce.onProduce}>
                    Produce
                  </Button>
                </PermissionGate>
              )
            : sendGate && (
                <PermissionGate verdict={sendGate} what="sending a message">
                  <Button size="xs" disabled={sendGate.kind === 'blocked'} onClick={onSend}>
                    Send
                  </Button>
                </PermissionGate>
              )}
        </>
      }
    />
  );
}

/** A value from the address, or the fallback when the address omitted it. */
function orDefault<T>(value: T | null | undefined, fallback: T): T {
  if (value == null) return fallback;
  return value;
}

/** The open message, or null when the address names none. */
function selectedMessage(id: string | undefined): string | null {
  if (id == null) return null;
  return id;
}

/** The subscription's kind once the cluster's roles have loaded. The id is not read before then: it throws. */
function subscriptionKindOf(loaded: boolean, id: () => string): string | undefined {
  if (!loaded) return undefined;
  return kindOf(id());
}

function messagesTitle(subscriptionName: string, openId: string | null): string {
  const words = subscriptionRefWords(subscriptionName);
  if (openId == null) return words;
  return `${words} › message ${openId}`;
}

function topicLogOf(partitioned: boolean, singleLog: boolean): boolean {
  return partitioned && !singleLog;
}

/** A topic's partitions, rather than one stream. */
function topicLog(partitioned: boolean, singleLog: boolean): boolean {
  return partitioned && !singleLog;
}

/** A merged browse: every partition of a topic, with no partition focused. */
function everyPartition(partitioned: boolean, singleLog: boolean, partition: number | null): boolean {
  return topicLog(partitioned, singleLog) && partition == null;
}

/** The rows of the page. A log read from its end is listed from its end, the newest first; from any other start it reads on. */
function visibleRows(allPartitions: boolean, latest: boolean, rawRows: MessageSummaryView[]): MessageSummaryView[] {
  const ordered = allPartitions ? orderLogRecords(rawRows) : rawRows;
  return latest ? [...ordered].reverse() : ordered;
}

/** Reading a log needs no write, so the notice about writes is not said over one. */
function writesUnproven(uncertain: boolean, partitioned: boolean): boolean {
  return uncertain && !partitioned;
}

function logBrowseControls(
  partitioned: boolean,
  singleLog: boolean,
  browse: PartitionBrowse,
  onBrowse: (next: PartitionBrowse) => void,
): ReactNode {
  if (!partitioned) return null;
  return <PartitionControls browse={browse} partitions={singleLog ? 1 : undefined} onBrowse={onBrowse} />;
}

function logNotices(partitioned: boolean, page: MessagePageView | undefined, browse: PartitionBrowse): ReactNode {
  if (!partitioned) return null;
  return <PartitionNotices page={page} browse={browse} />;
}

/** The text of a refused filter, shown beside the field: an unparsable one, or one over a masked field. */
function filterProblemOf(error: unknown): string | undefined {
  if (!(error instanceof ApiError)) return undefined;
  if (error.type.endsWith('filter-masked-field')) return error.message;
  if (error.type.endsWith('invalid-filter')) {
    // The detail names the keyword, operator or column and where it is; a near column is offered when there is one.
    const suggestion = error.problem.suggestion;
    return typeof suggestion === 'string' && suggestion
      ? `${error.message} Did you mean ${suggestion}?`
      : error.message;
  }
  return undefined;
}

/**
 * What a filtered log page read, said under the controls. While a filtered read is on its way the notice is already
 * there, so the answer arriving moves nothing.
 */
function scanNotice(active: boolean, pending: boolean, scan: ScanView | null | undefined): ReactNode {
  if (!active) return null;
  return (
    <Notice tone="info" title="What the filter read">
      {pending || !scan ? 'Reading the log…' : scanSummary(scan)}
    </Notice>
  );
}

function tableError(isError: boolean, error: unknown, refetch: () => unknown): ReactNode {
  if (!isError || filterProblemOf(error)) return undefined;
  return <ErrorState error={error} onRetry={() => void refetch()} />;
}

/** The partition a record detail is read from. A stream is always partition 0. */
function detailPartition(
  partitioned: boolean,
  singleLog: boolean,
  messagePartition: number | undefined,
  browsePartition: number | null,
): number | undefined {
  if (!partitioned) return undefined;
  if (singleLog) return 0;
  if (messagePartition != null) return messagePartition;
  if (browsePartition != null) return browsePartition;
  return undefined;
}

/**
 * Browse one subscription's messages (ADR-0021). Reached from a subscription row, not a
 * top-level tab. Node, filter and page are URL-owned (non-negotiable #9);
 * message selection is ephemeral (added in a later slice). The whole view is
 * gated on the `messageIo` capability — when it is not available the ledger
 * explains why and shows the `broker.xml` snippet, with no missing controls
 * (non-negotiable #5).
 */
export function MessagesView() {
  // `/` focuses this view's filter (ADR-0109).
  const filterRef = useRef<HTMLInputElement>(null);
  useFilterShortcut(filterRef);
  // Absolute timestamps here read the display zone from module state, so this
  // subscribes the view to a zone change (`app/timezone.ts`).
  const zone = useDisplayZone();
  const { clusterId, subscriptionName } = useParams({ strict: false }) as {
    clusterId: string;
    subscriptionName: string;
  };
  const search = useSearch({ strict: false }) as {
    node?: string;
    filter?: string;
    page?: number;
    message?: string;
    partition?: number;
    from?: string;
    value?: string;
    at?: string;
    messagePartition?: number;
    follow?: boolean;
    record?: string;
    pane?: 'closed';
    size?: number;
  };
  const navigate = useNavigate();

  const cluster = useCluster(clusterId);
  const roleIds = useRoleIds(clusterId);
  // The subscription's reference needs its kind, which the cluster view gives; until then nothing offers it.
  const subscription = useMemo(
    () => (roleIds.loaded ? refOf(roleIds.subscription(subscriptionName)) : undefined),
    [roleIds, subscriptionName],
  );
  const sendGate = useMessageGate(clusterId, 'message:send', 'Send messages', FEATURE.messagesSend);
  const produceGate = useMessageGate(clusterId, 'message:produce', 'Produce records', FEATURE.messagesSend);
  // A partitioned log is read from every partition, or one focused partition, and a start. A queue uses a selector.
  const subscriptionKind = subscriptionKindOf(roleIds.loaded, () => roleIds.subscription(subscriptionName));
  const { partitioned, kindInfo, singleLog } = logShapeOf(
    subscriptionKind ?? kindOf(subscriptionName),
    cluster.data?.kinds,
  );
  // A kind the system cannot browse is refused before anything is read.
  const browseRefusal = browseRefusalOf(cluster.data, kindInfo);
  // A stream is one log: it has no partition to name.
  const asked = browseOf(search);
  const browse = singleLog ? { ...asked, partition: null } : asked;
  // What the address says changes in one place; a change of what is listed leaves the open record behind.
  const setSearch = (next: Record<string, unknown>, replace = false) =>
    void navigate({ to: '.', replace, search: (prev: Record<string, unknown>) => ({ ...prev, ...next }) });
  const filter = useUrlFilter(search.filter, (next) =>
    setSearch({ filter: next, page: undefined, at: undefined, record: undefined }),
  );
  // The open message is in the destination, so a link to one message opens it (non-negotiable #9).
  const openId = selectedMessage(search.message);
  useTitlePart('resource', messagesTitle(subscriptionName, openId));
  const setOpenId = (id: string | null, recordPartition?: number | null) =>
    setSearch({
      message: id ?? undefined,
      messagePartition: id != null && recordPartition != null ? recordPartition : undefined,
    });
  const { selected, setSelected, toggleRow, toggleAll } = useRowSelection();
  const [sendOpen, setSendOpen] = useState(false);
  const [produceOpen, setProduceOpen] = useState(false);
  // What the pane shows while its menu is open: a message that is consumed meanwhile must not hand its place, and the
  // item pressed next, to another.
  const [pinned, setPinned] = useState<MessageSummaryView | null>(null);
  const selectionSlots = useClusterSlot('messages.selection', clusterId);
  const page = orDefault(search.page, 1);

  const size = orDefault(search.size, PAGE_SIZE);

  // Selection is ephemeral (D10): it goes with the rows it was made in, whatever changes which rows are listed.
  useEffect(
    () => setSelected(new Set()),
    [
      search.node,
      search.filter,
      search.partition,
      search.from,
      search.value,
      search.at,
      search.follow,
      page,
      size,
      setSelected,
    ],
  );

  const endpoints = useMemo(
    () => (cluster.data?.topology.nodes ?? []).flatMap((n) => n.endpoints).filter((e) => e.manageable),
    [cluster.data],
  );

  // Following reads a topic from its end through a stream, in place of the browse page.
  // A RabbitMQ stream is one log with no partitions to choose, and it can be followed as well.
  const stream = kindInfo?.id === STREAM_KIND;
  const followable = topicLogOf(partitioned, singleLog) || stream;
  const following = Boolean(search.follow) && followable;
  // Following and producing act on the topic, which is the subscription's destination: the resource the broker
  // reads and writes. Only a topic's page asks for it.
  const topicRow = useSubscription(
    clusterId,
    topicLogOf(partitioned, singleLog) && roleIds.loaded ? roleIds.subscription(subscriptionName) : undefined,
  ).subscription;
  const topicId = topicRow?.destination;
  const tailId = stream && roleIds.loaded ? roleIds.subscription(subscriptionName) : topicId;
  const tail = useLogTail(clusterId, tailId ?? undefined, {
    enabled: following,
    partition: browse.partition ?? undefined,
    filter: search.filter,
  });
  const setFollow = (on: boolean) =>
    setSearch({ follow: on ? true : undefined, message: undefined, messagePartition: undefined, record: undefined });
  const followPartition = (partition: number) => setSearch({ partition });

  // Block only on a known refusal. Since ADR-0049 D5 a feature is UNKNOWN until it has been tried, and blocking on
  // absence of evidence would lock every operator out of a working broker until something else happened to use it first.
  const browseFeature = featureStatus(cluster.data?.features, FEATURE.messagesBrowse, clusterId);
  const gated = browseFeature.known && !browseFeature.visible;
  const messages = useMessages(
    clusterId,
    subscriptionName,
    messageQuery(partitioned, singleLog, browse, search, page, size),
    !browseRefusal && !gated && !following,
  );
  const topicLogged = topicLogOf(partitioned, singleLog);
  // The server merges by the same order. Sorting here keeps a page that arrived partition by partition honest.
  const allPartitions = everyPartition(partitioned, singleLog, browse.partition);
  const fromEnd = partitioned && browse.from === 'latest';
  const listedRows = messages.data?.data ?? NO_ROWS;
  const browsed = useMemo(() => visibleRows(allPartitions, fromEnd, listedRows), [allPartitions, fromEnd, listedRows]);
  // A followed log lists what the stream delivered, newest first, as the server read it.
  const followed = useMemo(() => tail.records.map((record) => record.row), [tail.records]);
  const rows = following ? followed : browsed;

  // The record beside the list: the one the address names, or else the first of the page until the reader closes it.
  // The one offered stays while it is listed, so a page that refreshes does not change what is being read; a followed
  // log never holds still, so it offers none.
  const [held, setHeld] = useState<string | null>(null);
  const chosen = search.record === undefined ? undefined : rows.find((m) => messageKey(m) === search.record);
  const offers = search.record === undefined && search.pane !== 'closed' && !following;
  const offered = offers ? (rows.find((m) => messageKey(m) === held) ?? pinned ?? rows.at(0)) : undefined;
  if (offered && messageKey(offered) !== held) setHeld(messageKey(offered));
  const open = chosen ?? offered;
  const settled = following || (!messages.isPending && !messages.isPlaceholderData);
  const elsewhere = search.record !== undefined && !chosen && settled ? search.record : undefined;
  const beside = open !== undefined || elsewhere !== undefined;
  const closeRecord = () => {
    focusList(LIST);
    setSearch({ record: undefined, pane: 'closed' });
  };

  const shared = useMemo(() => sharedFields(rows), [rows]);
  const columns = useMemo(
    () => recordColumns({ zone, log: partitioned, partitions: allPartitions, beside, shared }),
    [zone, partitioned, allPartitions, beside, shared],
  );
  const setBrowse = (next: PartitionBrowse) =>
    setSearch({
      partition: next.partition ?? undefined,
      from: next.from === 'earliest' ? undefined : next.from,
      value: next.value,
      at: next.at,
      message: undefined,
      messagePartition: undefined,
      record: undefined,
    });

  // Reading a log needs no write, so the notice about writes is not said over one, and its late arrival moves nothing.
  const unproven = writesUnproven(browseFeature.uncertain, partitioned);

  const noun = singleLog ? kindInfo?.label.singular : undefined;
  // The rows of the page before stand until the new one arrives: nothing is said of them in the new one's words.
  const arriving = messages.isPlaceholderData;
  const words = arriving
    ? 'Reading…'
    : pageWords(messages.data, browse, Boolean(search.filter), partitioned, noun, endpoints);
  const header = (
    <MessagesHeader
      clusterId={clusterId}
      subscriptionName={subscriptionName}
      topic={topicLogged && topicId ? nameOf(topicId) : undefined}
      what={following ? null : <span>{words}</span>}
      sendGate={sendGate}
      onSend={() => setSendOpen(true)}
      produce={topicLogged ? { gate: produceGate, onProduce: () => setProduceOpen(true) } : undefined}
    />
  );

  const uncertainty = browseFeature.refusal ? (
    <FeatureRefusedNotice status={browseFeature} />
  ) : unproven ? (
    <Notice tone="info" title="Not yet established for this connection">
      No change to messages has been tried here yet. The first one shows whether this account may make it.
    </Notice>
  ) : null;

  if (browseRefusal) {
    return (
      <Page>
        {header}
        <EmptyState kind="empty" title="These messages cannot be browsed" description={browseRefusal} />
      </Page>
    );
  }

  if (gated && browseFeature.entry) {
    return (
      <FeatureUnavailable
        clusterId={clusterId}
        entry={browseFeature.entry}
        redacted={cluster.data?.features.redacted}
      />
    );
  }

  // Where the listed messages are, as the answer that lists them says: the page before stands in until the next arrives.
  const listedOn = { page: messages.data?.page ?? page, size: messages.data?.pageSize ?? size };
  const exported = following ? tail.records : browsed.map(fromRow);
  // An unavailable total is stated, never read as zero: the page count is then unknown too.
  const total = messages.data?.count;

  // Picked rows win; otherwise the selector in force, otherwise the whole subscription.
  // A message id is opaque (a Classic id holds colons), so it is never parsed. A merged log row is named by
  // `partition:offset` and is picked as a record, not by id.
  const pickedIds = partitioned ? [] : [...selected];
  // A log's filter is Rahdar's own dialect, which no selection slot can carry to a broker.
  const selection = selectionOf(pickedIds, partitioned ? undefined : search.filter);
  // A selector's match count is the preview's to establish; the page's total is the whole subscription.
  const pickedRecords = partitioned ? recordsOf(selected) : [];
  const selectionTotal = pickedRecords.length > 0 ? pickedRecords.length : selectionTotalOf(selection, total);

  // A node Rahdar could not reach contributes no rows, which looks exactly like a subscription with none.
  const unreachable = (cluster.data?.topology.nodes ?? [])
    .flatMap((n) => n.endpoints)
    .filter((e) => e.lastError)
    .map((e) => e.name);
  const selector = selectorField(partitioned);
  const setNode = (node: string | null) => setSearch({ node: node || undefined, page: undefined, record: undefined });

  const steps: Step[] = [];
  let foot: (string | null)[] = [];
  if (messages.data && !following) {
    if (partitioned) {
      foot = logFootWords(singleLog, browse, messages.data);
      for (const { label, name, to } of logSteps(browse, messages.data, PAGE_SIZE)) {
        steps.push({ label, name, onStep: () => setBrowse(to) });
      }
    } else {
      const turn = (to: number) => setSearch({ page: to > 1 ? to : undefined, record: undefined });
      const got = messages.data.data.length;
      foot = queueFootWords(messages.data, page, size);
      const smaller = messages.data.truncated ? SMALLER.find((n) => n <= got && n < size) : undefined;
      if (smaller !== undefined) {
        // The same first message, in pages that fit: what was cut off is then on the next one.
        const at = Math.floor(((page - 1) * size) / smaller) + 1;
        steps.push({
          label: `Pages of ${smaller}`,
          onStep: () => setSearch({ size: smaller, page: at > 1 ? at : undefined, record: undefined }),
        });
      }
      if (page > 1 || messages.data.hasNext) {
        steps.push(
          { label: 'Previous', disabled: page <= 1, onStep: () => turn(page - 1) },
          { label: 'Next', disabled: !messages.data.hasNext, onStep: () => turn(page + 1) },
        );
      }
    }
  }

  const filterField = singleLog ? null : (
    <TextInput
      ref={filterRef}
      className={classes.filter}
      aria-label={selector.label}
      placeholder={selector.placeholder}
      error={filterProblemOf(messages.error)}
      description={selector.help}
      classNames={{ description: classes.help, wrapper: classes.flush }}
      value={filter.text}
      onChange={(e) => filter.type(e.currentTarget.value)}
      size="xs"
    />
  );
  // The bar that held the focus goes with the picks, so the list takes it.
  const clearPicked = () => {
    focusList(LIST);
    setSelected(new Set());
  };
  const elsewhereItems = (
    <SelectionSlots
      slots={selectionSlots}
      clusterId={clusterId}
      subscription={subscription}
      node={search.node}
      selection={selection}
      records={pickedRecords.length > 0 ? pickedRecords : undefined}
      total={selectionTotal}
      onClear={clearPicked}
    />
  );
  const bySelector = (action: 'move' | 'retry' | 'delete' | 'expire') => (
    <SelectorItem
      clusterId={clusterId}
      subscriptionName={subscriptionName}
      node={search.node}
      action={action}
      empty={total === 0}
    />
  );
  // One bar in one place: where to read and what to keep, or, once rows are picked, what can be done to them.
  const bar =
    selected.size > 0 ? (
      <div className={classes.bar} data-picked>
        <MessageActions
          clusterId={clusterId}
          subscriptionName={subscriptionName}
          node={search.node}
          selected={selected}
          onCleared={clearPicked}
        />
        {/* On one line, so that the rows stay where they were when the first of them is picked. */}
        {selectionSlots.length > 0 ? (
          <ActionsMenu>
            <MenuSection label="Operate">{elsewhereItems}</MenuSection>
          </ActionsMenu>
        ) : null}
      </div>
    ) : (
      <div className={classes.bar} role="group" aria-label="Message filters">
        {logBrowseControls(partitioned, singleLog, browse, setBrowse)}
        <NodePicker endpoints={endpoints} partitioned={partitioned} value={search.node} onChange={setNode} />
        {filterField}
        {followable ? (
          <Switch size="xs" label="Follow" checked={following} onChange={(e) => setFollow(e.currentTarget.checked)} />
        ) : null}
        <ActionsMenu>
          <MenuSection label="Operate">
            {bySelector('move')}
            {bySelector('retry')}
            {elsewhereItems}
          </MenuSection>
          {followable ? <ExportItems records={exported} topic={subscriptionRefWords(subscriptionName)} /> : null}
          <MenuSection label="Destroy">
            {bySelector('delete')}
            {bySelector('expire')}
            <PurgeSubscription
              clusterId={clusterId}
              subscriptionName={subscriptionName}
              node={search.node}
              moves={partitioned}
            />
          </MenuSection>
        </ActionsMenu>
      </div>
    );

  const openWhole = (key: string) => {
    const [at] = recordsOf([key]);
    void setOpenId(partitioned && at ? String(at.offset) : key, partitioned ? at?.partition : undefined);
  };
  const menuFor = (m: MessageSummaryView, restoreFocus?: () => void) =>
    subscription ? (
      <ResourceActions
        kind="message"
        clusterId={clusterId}
        target={{
          subscription,
          position: m.position,
          node: search.node,
          ...(m.partition != null ? { partition: m.partition } : {}),
          ...(partitioned ? {} : { listedOn: { ...listedOn, filter: search.filter } }),
        }}
        restoreFocus={restoreFocus}
      />
    ) : null;

  return (
    <Page fill>
      {header}
      {topicLogged && topicId && topicRow ? (
        <TopicGroups clusterId={clusterId} topicId={topicId} currentId={topicRow.id} />
      ) : null}
      {uncertainty}
      {following ? null : logNotices(partitioned, messages.data, browse)}
      {scanNotice(
        partitioned && !following && Boolean(search.filter) && !filterProblemOf(messages.error),
        messages.isPlaceholderData || messages.isPending,
        messages.data?.scan,
      )}
      {/* Below the controls, so what the read has to say arrives under them and never pushes them down. */}
      {following ? (
        <FollowStatus tail={tail} onFollowPartition={followPartition} estimatedEnd={stream} />
      ) : (
        <>{messages.data?.bound ? <BrowseWindowNotice bound={messages.data.bound} /> : null}</>
      )}

      <Split
        detailLabel="The open record"
        offered={chosen === undefined && elsewhere === undefined}
        onClose={closeRecord}
        detail={
          open ? (
            <RecordPane
              key={messageKey(open)}
              source={{
                clusterId,
                subscriptionName,
                node: search.node,
                filter: partitioned ? undefined : search.filter,
                partition: detailPartition(partitioned, singleLog, open.partition ?? undefined, browse.partition),
                listedOn: partitioned ? undefined : listedOn,
              }}
              record={open}
              actions={menuFor(open)}
              onHold={(on) => setPinned(on ? open : null)}
              onWhole={() => void setOpenId(open.position, open.partition)}
              onClose={closeRecord}
            />
          ) : elsewhere === undefined ? null : (
            <RecordElsewhere
              title={elsewhereWords(elsewhere, partitioned)}
              onWhole={() => openWhole(elsewhere)}
              onClose={closeRecord}
            />
          )
        }
        list={
          <div className={records.listing}>
            <DataTable
              label={LIST}
              storageKey={partitioned ? 'records' : 'messages'}
              openKey={open && messageKey(open)}
              height="fill"
              columns={columns}
              data={rows}
              rowKey={messageKey}
              toolbar={{
                start: bar,
              }}
              loading={following ? tail.status === 'connecting' : messages.isPending}
              error={following ? undefined : tableError(messages.isError, messages.error, () => messages.refetch())}
              rowClassName={(m) =>
                following && tail.releasedKeys.has(`${m.partition}:${m.position}`) ? classes.released : undefined
              }
              onRowClick={(m) => setSearch({ record: messageKey(m), pane: undefined })}
              onFollow={(m) => setSearch({ record: messageKey(m), pane: undefined }, true)}
              selectable
              selected={selected}
              onToggleRow={toggleRow}
              onToggleAll={toggleAll}
              rowMenu={{
                label: (m) => `message ${m.position}`,
                render: (m, menu) => menuFor(m, menu.restoreFocus),
              }}
              empty={
                following ? (
                  <EmptyState
                    kind="empty"
                    title="Waiting for new records"
                    description="Only records written from now on appear here."
                  />
                ) : (
                  <MessagesEmpty
                    past={
                      !partitioned && page > 1 && messages.data
                        ? { count: total, onFirst: () => setSearch({ page: undefined, record: undefined }) }
                        : undefined
                    }
                    filtered={Boolean(search.filter)}
                    unreachable={unreachable}
                    onClearSelector={filter.clear}
                    partitioned={partitioned}
                    singleLog={singleLog}
                    allPartitions={allPartitions}
                    scan={messages.data?.scan}
                    filterProblem={Boolean(filterProblemOf(messages.error))}
                  />
                )
              }
            />
            <ListFoot words={arriving ? [] : foot} steps={steps} inert={arriving} />
          </div>
        }
      />

      <MessageDetailPanel
        clusterId={clusterId}
        subscriptionName={subscriptionName}
        messageId={openId}
        node={search.node}
        filter={partitioned ? undefined : search.filter}
        partition={detailPartition(partitioned, singleLog, search.messagePartition, browse.partition)}
        listedOn={partitioned ? undefined : { page, size }}
        onClose={() => setOpenId(null)}
      />

      {topicLogOf(partitioned, singleLog) ? (
        <ProduceRecord
          clusterId={clusterId}
          subscriptionName={subscriptionName}
          topicId={topicId ?? undefined}
          opened={produceOpen}
          onClose={() => setProduceOpen(false)}
        />
      ) : (
        <SendMessage
          clusterId={clusterId}
          subscriptionName={subscriptionName}
          node={search.node}
          opened={sendOpen}
          onClose={() => setSendOpen(false)}
        />
      )}
    </Page>
  );
}
