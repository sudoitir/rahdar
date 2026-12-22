import { useEffect, useMemo, useState, useRef, type Dispatch, type ReactNode, type SetStateAction } from 'react';
import { Button, Group, Select, Switch, Text, TextInput } from '@mantine/core';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';
import { useDebouncedValue } from '@mantine/hooks';

import { useCluster, useRoleIds } from '../clusters/index.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { FeatureRefusedNotice } from '../../kernel/shell/FeatureRefusedNotice.tsx';
import { FeatureUnavailable } from '../../kernel/shell/FeatureUnavailable.tsx';
import { featureStatus, useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { kindOf, nameOf, refOf, subscriptionRefWords } from '../../kernel/api/resourceId.ts';
import { verbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { ApiError } from '../../kernel/api/request.ts';
import { useMessages, type MessagePageView, type MessageSummaryView, type ScanView } from './api.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { messageColumns } from './columns.ts';
import { ExportMenu } from './ExportMenu.tsx';
import { fromRow } from './exportPage.ts';
import { BrowseWindowNotice } from './BrowseWindowNotice.tsx';
import { FollowStatus } from './FollowStatus.tsx';
import { useLogTail } from './useLogTail.ts';
import {
  browseOf,
  formatResume,
  MERGED_ORDER,
  messageQuery,
  LOG_FILTER_HELP,
  orderLogRecords,
  scanRange,
  scanSummary,
  type PartitionBrowse,
} from './partitionBrowse.ts';
import { PartitionControls, PartitionNotices } from './PartitionControls.tsx';
import { useMessageGate } from './gates.ts';
import { MessageDetailPanel } from './MessageDetailPanel.tsx';
import { MessageActions } from './MessageActions.tsx';
import { PurgeSubscription } from './PurgeSubscription.tsx';
import { useSubscription } from '../resources/index.ts';
import { searchLocation } from '../sql/index.ts';
import { ProduceRecord } from './ProduceRecord.tsx';
import { SendMessage } from './SendMessage.tsx';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import type { MessageSelection } from '../../kernel/slots.ts';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { useTitlePart } from '../../kernel/shell/pageTitle.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';
import classes from './MessagesView.module.css';

const PAGE_SIZE = 200;

const NO_ROWS: MessageSummaryView[] = [];

/** The kind of a RabbitMQ stream: an append-only log read by offset. */
const STREAM_KIND = 'rabbitmq.stream';

/** An offset repeats across partitions, so a merged row is named by both. A queue has only its position. */
const messageKey = (m: MessageSummaryView) => (m.partition == null ? m.position : `${m.partition}:${m.position}`);

/** "12 messages", or why the total is not known. */
function countLabel(page: { count?: number | null; countUnavailable?: string | null }): string {
  if (page.count == null) return `total unavailable — ${page.countUnavailable ?? 'the broker did not report it'}`;
  return `${page.count} message${page.count === 1 ? '' : 's'}`;
}

/** Picked rows win; otherwise the selector in force, otherwise the whole subscription. */
function selectionOf(pickedIds: string[], filter: string | undefined): MessageSelection {
  if (pickedIds.length > 0) return { kind: 'ids', ids: pickedIds };
  return filter ? { kind: 'filter', filter } : { kind: 'all' };
}

/** The picked rows of a partitioned log as records: a merged row's key is `partition:offset`, which no number can hold. */
function recordsOf(keys: ReadonlySet<string>): { partition: number; offset: number }[] {
  return [...keys].flatMap((key) => {
    const match = /^(\d+):(\d+)$/.exec(key);
    return match ? [{ partition: Number(match[1]), offset: Number(match[2]) }] : [];
  });
}

/** The last page of a total, or none while the total is not known. */
function lastPageOf(total: number | null | undefined): number | null {
  return total == null ? null : Math.max(1, Math.ceil(total / PAGE_SIZE));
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
}: Readonly<{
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
        description="This stream has no record at or after the start you chose. Choose the earliest record or an earlier time."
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
            ? 'No partition has a committed record at or after the start you chose. Choose the earliest record, one partition or an earlier time.'
            : 'This partition has no committed record at or after the start you chose. Choose the earliest record, another partition or an earlier time.'
        }
      />
    );
  }
  if (filtered) {
    return (
      <EmptyState
        kind="filtered"
        title="No message matches this selector"
        description="The selector excludes every message in this subscription. Clear it to browse them all."
        onClearFilters={onClearSelector}
      />
    );
  }
  if (unreachable.length > 0) {
    return <EmptyState kind="unreachable" title="No messages could be listed" nodes={unreachable} />;
  }
  return (
    <EmptyState
      kind="empty"
      title="This subscription has no messages"
      description="Messages wait in a subscription until a consumer takes them, and leave it when one does. Use Send above to add one."
    />
  );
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

/** The page the header describes: a partition of a log, or a count read from one node. */
function messagesHeading(
  page: MessagePageView | undefined,
  partitioned: boolean,
  partition: number | null,
  endpoints: readonly { id: string; name: string }[],
  singleLog?: string,
): string {
  if (!partitioned) {
    if (!page) return 'Reading the subscription…';
    const node = endpoints.find((endpoint) => endpoint.id === page.node)?.name ?? 'the live node';
    return `${countLabel(page)} · read from ${node}`;
  }
  if (singleLog) return page ? singleLog : 'Reading the subscription…';
  // A topic says how it is read from the first paint, so the sentence arriving moves nothing.
  const hidden =
    page?.log?.uncommittedHidden === false
      ? ''
      : '. Only committed records are shown: those of a transaction that is still open or was aborted are not.';
  return partition == null ? `Every partition${hidden}` : `Partition ${partition}${hidden}`;
}

/** The selector field of a queue, or the explanation that a log has no selector. */
function selectorField(partitioned: boolean, singleLog: boolean, filter: string) {
  if (singleLog) {
    return {
      label: 'Message selector',
      placeholder: undefined,
      description: 'A stream has no selector. Choose where to start reading, an offset or a time.',
      value: '',
      width: '22rem',
    };
  }
  if (partitioned) {
    return {
      label: 'Filter (SQL WHERE)',
      placeholder: "key = 'order-7' AND size > 100",
      description: LOG_FILTER_HELP,
      value: filter,
      width: '26rem',
    };
  }
  return {
    label: 'Message selector',
    placeholder: "Selector, e.g. region = 'eu'",
    description: undefined,
    value: filter,
    width: '17.5rem',
  };
}

/**
 * Where the browse stands. A queue's page number is a short status that stays beside the controls (`inline`); the
 * group's offset on a log is a sentence, which is said on its own line under the toolbar (`note`).
 */
function browsePosition(
  partitioned: boolean,
  singleLog: boolean,
  partition: number | null,
  log: MessagePageView['log'],
  page: number,
  lastPage: number | null,
  pending: boolean,
) {
  // A stream is read by offset; no consumer group stands anywhere on it.
  if (singleLog) return { inline: null, note: null };
  if (partitioned) {
    // A merged page has no one offset for the group. Focusing a partition is what shows it.
    if (partition == null) {
      return {
        inline: null,
        note: 'The consumer group has read each partition to its own offset. Focus one partition to see how far.',
      };
    }
    if (log?.subscriptionPosition == null) {
      return { inline: null, note: 'How far the consumer group has read this partition is unavailable.' };
    }
    return {
      inline: null,
      note: `The consumer group has read partition ${log.partition ?? partition} up to offset ${log.subscriptionPosition.toLocaleString()}: the records from there on are still unread.`,
    };
  }
  // Until the first page answers nothing is known, so nothing is claimed; the box keeps the width of the settled text.
  let pages = `page ${page}`;
  if (!pending) pages = lastPage == null ? `page ${page} · total unavailable` : `page ${page} of ${lastPage}`;
  return {
    inline: (
      <Text size="xs" c="dimmed" miw="6rem" ta="end">
        {pages}
      </Text>
    ),
    note: null,
  };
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
      label="Node to browse"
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
}: Readonly<{
  clusterId: string;
  subscription: ReturnType<typeof refOf> | undefined;
  node: string | undefined;
  selection: MessageSelection;
  records: { partition: number; offset: number }[] | undefined;
  total: number | null;
  onClear: () => void;
}>) {
  const slots = useClusterSlot('messages.selection', clusterId);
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
    />
  ));
}

/** What the header says of the page: the refusal, or the partition or node the page was read from. */
interface HeaderDescription {
  /** Whether the kind cannot be browsed. */
  refused: boolean;
  page: MessagePageView | undefined;
  partition: number | null;
  endpoints: readonly { id: string; name: string }[];
  logNoun: string | undefined;
  /** Whether the line keeps its height while the page loads. */
  stable: boolean;
}

function MessagesHeader({
  clusterId,
  subscriptionName,
  node,
  partitioned,
  description,
  sendGate,
  onSend,
  produce,
}: Readonly<{
  clusterId: string;
  subscriptionName: string;
  node: string | undefined;
  partitioned: boolean;
  description: HeaderDescription;
  /** `null` when the cluster cannot send messages: the control is not offered. */
  sendGate: GateVerdict | null;
  onSend: () => void;
  /** On a topic, Produce takes the place of Send, which a log refuses. */
  produce?: { gate: GateVerdict | null; onProduce: () => void };
}>) {
  const text = description.refused
    ? 'This kind of queue cannot be read, only sent to and purged.'
    : messagesHeading(description.page, partitioned, description.partition, description.endpoints, description.logNoun);
  const cluster = useCluster(clusterId);
  // Message search is offered only where the cluster can read messages; the page itself checks the permission.
  const searchable = useClusterFeature(clusterId, FEATURE.messagesBrowse).visible;
  return (
    <PageHeader
      title="Messages"
      meta={
        <>
          <Link to={`/clusters/${clusterId}/subscriptions`} className={linkClasses.link}>
            All subscriptions
          </Link>
          <span className={classes.subscription}>{subscriptionRefWords(subscriptionName)}</span>
        </>
      }
      description={<span className={description.stable ? classes.stableHeading : undefined}>{text}</span>}
      actions={
        <>
          {searchable && cluster.data ? (
            <Button variant="default" component={Link} {...searchLocation(cluster.data.name, nameOf(subscriptionName))}>
              Search messages
            </Button>
          ) : null}
          {produce
            ? produce.gate && (
                <PermissionGate verdict={produce.gate} what="producing a record">
                  <Button disabled={produce.gate.kind === 'blocked'} onClick={produce.onProduce}>
                    Produce
                  </Button>
                </PermissionGate>
              )
            : sendGate && (
                <PermissionGate verdict={sendGate} what="sending a message">
                  <Button disabled={sendGate.kind === 'blocked'} onClick={onSend}>
                    Send
                  </Button>
                </PermissionGate>
              )}
          <PurgeSubscription
            clusterId={clusterId}
            subscriptionName={subscriptionName}
            node={node}
            moves={partitioned}
          />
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

function visibleRows(allPartitions: boolean, rawRows: MessageSummaryView[]): MessageSummaryView[] {
  if (allPartitions) return orderLogRecords(rawRows);
  return rawRows;
}

/** Reading a log needs no write, so the notice about writes is not said over one. */
function writesUnproven(uncertain: boolean, partitioned: boolean): boolean {
  return uncertain && !partitioned;
}

function streamNoun(singleLog: boolean, singular: string | undefined): string | undefined {
  if (!singleLog) return undefined;
  return singular;
}

/** The offset after this page of one focused partition, when that partition has more. */
function focusedNext(partition: number | null, next: number | null | undefined): number | null {
  if (partition == null || next == null) return null;
  return next;
}

/** Where a merged page continues, or null when this browse is one partition or the page is finished. */
function resumeText(partition: number | null, page: MessagePageView | undefined): string | null {
  const resume = page?.log?.resume;
  if (partition != null || resume == null || resume.length === 0) return null;
  return formatResume(resume);
}

function logBrowseControls(
  partitioned: boolean,
  singleLog: boolean,
  browse: PartitionBrowse,
  page: MessagePageView | undefined,
  onBrowse: (next: PartitionBrowse) => void,
): ReactNode {
  if (!partitioned) return null;
  return (
    <PartitionControls
      browse={browse}
      partitions={singleLog ? 1 : undefined}
      onBrowse={onBrowse}
      next={focusedNext(browse.partition, page?.log?.next)}
      resume={resumeText(browse.partition, page)}
    />
  );
}

function mergedOrderNotice(show: boolean): ReactNode {
  if (!show) return null;
  return (
    <Notice tone="info" title="Every partition, one page">
      {`${MERGED_ORDER} This page holds at most ${PAGE_SIZE} records. It is the next window of each partition, not one order of the whole log.`}
    </Notice>
  );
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
  const browse = browseOf(search);
  const columns = useMemo(
    () => messageColumns(zone, partitioned, partitioned && !singleLog),
    [zone, partitioned, singleLog],
  );
  const [filter, setFilter] = useState(orDefault(search.filter, ''));
  const [debounced] = useDebouncedValue(filter, 250);
  // The open message is in the destination, so a link to one message opens it (non-negotiable #9).
  const openId = selectedMessage(search.message);
  useTitlePart('resource', messagesTitle(subscriptionName, openId));
  const setOpenId = (id: string | null, recordPartition?: number | null) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({
        ...prev,
        message: id ?? undefined,
        messagePartition: id != null && recordPartition != null ? recordPartition : undefined,
      }),
    });
  const { selected, setSelected, toggleRow, toggleAll } = useRowSelection();
  const [sendOpen, setSendOpen] = useState(false);
  const [produceOpen, setProduceOpen] = useState(false);
  const page = orDefault(search.page, 1);

  // Selection is ephemeral (D10) — reset on any navigation of node / filter / page.
  useEffect(() => setSelected(new Set()), [search.node, search.filter, page, setSelected]);

  useEffect(() => {
    if ((search.filter ?? '') === debounced) return;
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({
        ...prev,
        filter: debounced || undefined,
        page: undefined,
        at: undefined,
      }),
    });
  }, [debounced, navigate, search.filter]);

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
  const topicId = useSubscription(
    clusterId,
    topicLogOf(partitioned, singleLog) && roleIds.loaded ? roleIds.subscription(subscriptionName) : undefined,
  ).subscription?.destination;
  const tailId = stream && roleIds.loaded ? roleIds.subscription(subscriptionName) : topicId;
  const tail = useLogTail(clusterId, tailId ?? undefined, {
    enabled: following,
    partition: browse.partition ?? undefined,
    filter: search.filter,
  });
  const setFollow = (on: boolean) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({
        ...prev,
        follow: on ? true : undefined,
        message: undefined,
        messagePartition: undefined,
      }),
    });
  const followPartition = (partition: number) =>
    navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, partition }) });

  // Block only on a known refusal. Since ADR-0049 D5 a feature is UNKNOWN until it has been tried, and blocking on
  // absence of evidence would lock every operator out of a working broker until something else happened to use it first.
  const browseFeature = featureStatus(cluster.data?.features, FEATURE.messagesBrowse, clusterId);
  const gated = browseFeature.known && !browseFeature.visible;
  const messages = useMessages(
    clusterId,
    subscriptionName,
    messageQuery(partitioned, singleLog, browse, search, page, PAGE_SIZE),
    !browseRefusal && !gated && !following,
  );
  const setBrowse = (next: PartitionBrowse) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({
        ...prev,
        partition: next.partition ?? undefined,
        from: next.from === 'earliest' ? undefined : next.from,
        value: next.value,
        at: next.at,
        message: undefined,
        messagePartition: undefined,
      }),
    });

  // Reading a log needs no write, so the notice about writes is not said over one, and its late arrival moves nothing.
  const unproven = writesUnproven(browseFeature.uncertain, partitioned);

  const header = (
    <MessagesHeader
      clusterId={clusterId}
      subscriptionName={subscriptionName}
      node={search.node}
      partitioned={partitioned}
      description={{
        refused: browseRefusal !== undefined,
        page: messages.data,
        partition: browse.partition,
        endpoints,
        logNoun: streamNoun(singleLog, kindInfo?.label.singular),
        stable: topicLog(partitioned, singleLog),
      }}
      sendGate={sendGate}
      onSend={() => setSendOpen(true)}
      produce={
        topicLogOf(partitioned, singleLog) ? { gate: produceGate, onProduce: () => setProduceOpen(true) } : undefined
      }
    />
  );

  const uncertainty = browseFeature.refusal ? (
    <FeatureRefusedNotice status={browseFeature} />
  ) : unproven ? (
    <Notice tone="info" title="Not yet established for this connection">
      No management write has been attempted here yet, so Rahdar cannot say for certain that message operations will
      work. They are offered anyway — the first one settles it.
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

  const rawRows = orDefault(messages.data?.data, NO_ROWS);
  // The server merges by the same order. Sorting here keeps a page that arrived partition by partition honest.
  const allPartitions = everyPartition(partitioned, singleLog, browse.partition);
  const browsed = visibleRows(allPartitions, rawRows);
  // A followed log lists what the stream delivered, newest first, as the server read it.
  const rows = following ? tail.records.map((record) => record.row) : browsed;
  const exported = following ? tail.records : browsed.map(fromRow);
  // An unavailable total is stated, never read as zero: the page count is then unknown too.
  const total = messages.data?.count;
  const lastPage = lastPageOf(total);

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
  // The destination follows the field once typing pauses, so clearing the field clears the selector.
  const clearSelector = () => setFilter('');
  const selector = selectorField(partitioned, singleLog, filter);

  const setNode = (node: string | null) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, node: node || undefined, page: undefined }),
    });

  const position = browsePosition(
    partitioned,
    singleLog,
    browse.partition,
    messages.data?.log,
    page,
    lastPage,
    messages.isPending,
  );

  const onTopicLog = topicLogOf(partitioned, singleLog);
  const filterField = (
    <TextInput
      ref={filterRef}
      className={onTopicLog ? classes.logFilter : undefined}
      label={selector.label}
      placeholder={selector.placeholder}
      description={selector.description}
      disabled={singleLog}
      error={filterProblemOf(messages.error)}
      value={selector.value}
      onChange={(e) => setFilter(e.currentTarget.value)}
      w={selector.width}
      size="xs"
    />
  );

  return (
    <Page fill>
      {header}
      {uncertainty}
      <Toolbar
        label="Message filters"
        start={
          <>
            {logBrowseControls(partitioned, singleLog, browse, messages.data, setBrowse)}
            {onTopicLog ? null : filterField}
            <NodePicker endpoints={endpoints} partitioned={partitioned} value={search.node} onChange={setNode} />
          </>
        }
        end={
          // One row of controls, all the height of a toolbar control; what the position says is under it, not in it.
          <Group gap="sm" wrap="nowrap" align="center">
            {followable ? (
              <>
                <div className={classes.follow}>
                  <Switch
                    size="md"
                    label="Follow"
                    checked={following}
                    onChange={(e) => setFollow(e.currentTarget.checked)}
                  />
                </div>
                <ExportMenu records={exported} topic={subscriptionRefWords(subscriptionName)} />
              </>
            ) : null}
            {position.inline}
            <SelectionSlots
              clusterId={clusterId}
              subscription={subscription}
              node={search.node}
              selection={selection}
              records={pickedRecords.length > 0 ? pickedRecords : undefined}
              total={selectionTotal}
              onClear={() => setSelected(new Set())}
            />
          </Group>
        }
      />
      {/* A topic's record filter is a line of its own under the controls, so the controls and the actions at the end
          share the first line instead of the actions wrapping under a wide filter. */}
      {onTopicLog ? (
        <Toolbar
          label="Record filter"
          start={
            <>
              {filterField}
              {following ? null : (
                <div className={classes.scanSlot}>
                  {logNotices(partitioned, messages.data, browse)}
                  {scanNotice(
                    Boolean(search.filter) && !filterProblemOf(messages.error),
                    messages.isPlaceholderData || messages.isPending,
                    messages.data?.scan,
                  )}
                </div>
              )}
            </>
          }
        />
      ) : null}
      {partitioned && !singleLog ? <div className={classes.helper}>{position.note}</div> : null}

      <MessageActions
        clusterId={clusterId}
        subscriptionName={subscriptionName}
        node={search.node}
        selected={selected}
        empty={total === 0}
        onCleared={() => setSelected(new Set())}
      />

      {/* Below the controls, so what the read has to say arrives under them and never pushes them down. */}
      {following ? (
        <FollowStatus tail={tail} onFollowPartition={followPartition} estimatedEnd={stream} />
      ) : (
        <>
          {mergedOrderNotice(allPartitions)}
          {messages.data?.bound ? <BrowseWindowNotice bound={messages.data.bound} /> : null}
        </>
      )}

      <DataTable
        label="Messages"
        storageKey="messages"
        height="fill"
        columns={columns}
        data={rows}
        rowKey={messageKey}
        loading={following ? tail.status === 'connecting' : messages.isPending}
        error={following ? undefined : tableError(messages.isError, messages.error, () => messages.refetch())}
        rowClassName={(m) =>
          following && tail.releasedKeys.has(`${m.partition}:${m.position}`) ? classes.released : undefined
        }
        onRowClick={(m) => setOpenId(m.position, m.partition)}
        selectable
        selected={selected}
        onToggleRow={toggleRow}
        onToggleAll={toggleAll}
        rowMenu={{
          label: (m) => `message ${m.position}`,
          render: (m, menu) =>
            subscription ? (
              <ResourceActions
                kind="message"
                clusterId={clusterId}
                target={{
                  subscription,
                  position: m.position,
                  node: search.node,
                  ...(m.partition != null ? { partition: m.partition } : {}),
                }}
                restoreFocus={menu.restoreFocus}
              />
            ) : null,
        }}
        empty={
          following ? (
            <EmptyState
              kind="empty"
              title="Waiting for new records"
              description="Following starts at the end of the log, so only records written from now on appear here. Turn Follow off to browse what is already there."
            />
          ) : (
            <MessagesEmpty
              filtered={Boolean(search.filter)}
              unreachable={unreachable}
              onClearSelector={clearSelector}
              partitioned={partitioned}
              singleLog={singleLog}
              allPartitions={allPartitions}
              scan={messages.data?.scan}
              filterProblem={Boolean(filterProblemOf(messages.error))}
            />
          )
        }
      />

      <MessageDetailPanel
        clusterId={clusterId}
        subscriptionName={subscriptionName}
        messageId={openId}
        node={search.node}
        filter={partitioned ? undefined : search.filter}
        partition={detailPartition(partitioned, singleLog, search.messagePartition, browse.partition)}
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
