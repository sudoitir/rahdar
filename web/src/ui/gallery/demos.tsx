import { useState, type ReactElement, type ReactNode } from 'react';
import {
  Button,
  Checkbox,
  Group,
  Menu,
  NativeSelect,
  NumberInput,
  Radio,
  Switch,
  Textarea,
  TextInput,
} from '@mantine/core';
import { IconTrash } from '@tabler/icons-react';

import { ActionMenuItem } from '../ActionMenuItem.tsx';
import { BacklogCell } from '../BacklogCell.tsx';
import { CapabilityGate } from '../CapabilityGate.tsx';
import { CapabilityReason } from '../CapabilityReason.tsx';
import { CodeEditor } from '../CodeEditor.tsx';
import { ConfirmDialog, type ConfirmDialogProps } from '../ConfirmDialog.tsx';
import { DescriptionList } from '../DescriptionList.tsx';
import { DiagramView } from '../DiagramView.tsx';
import { EmptyState } from '../EmptyState.tsx';
import { ErrorState } from '../ErrorState.tsx';
import { FieldRow } from '../FieldRow.tsx';
import { HeldRequestLink } from '../HeldRequestLink.tsx';
import { HoldToConfirm } from '../HoldToConfirm.tsx';
import { IdentityBasisNote } from '../IdentityBasisNote.tsx';
import { KindField } from '../KindField.tsx';
import { Row, Rows } from '../ListRows.tsx';
import { LoadingState } from '../LoadingState.tsx';
import { NodeOutcomeSummary } from '../NodeOutcomeSummary.tsx';
import { Notice } from '../Notice.tsx';
import { Page } from '../Page.tsx';
import { PageHeader } from '../PageHeader.tsx';
import { Pager } from '../Pager.tsx';
import { GovernedValue, RedactionMarks, WithheldNotice } from '../RedactedValue.tsx';
import { ReplicaLagNotice } from '../ReplicaLagNotice.tsx';
import { Section } from '../Section.tsx';
import { Stat } from '../Stat.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import { DataTable, type Column } from '../table/index.ts';
import { Toolbar } from '../Toolbar.tsx';
import {
  APPLIED,
  BLOCKED,
  CAPABILITY_SNIPPET,
  DIAGRAM_EDGES,
  DIAGRAM_NODES,
  FAILED,
  PARTIAL,
  PREVIEW,
  QUEUES,
  type Queue,
} from './fixtures.ts';
import classes from './gallery.module.css';
import { TokenSection } from './TokenSection.tsx';
import type { PartIdFrom, StateOf } from './registry.ts';

/** The demos of every part that needs nothing outside `ui/`, one function per state, typed against the registry. */
export type DemoSet<S extends 'ui' | 'shell'> = {
  [P in PartIdFrom<S>]: { [K in StateOf<P>]: () => ReactElement };
};

const noop = () => undefined;

const TONES: Record<string, 'warning' | 'danger' | undefined> = { Degraded: 'warning', Paused: 'danger' };

const GRID_COLUMNS: Column<Queue>[] = [
  { id: 'name', header: 'Queue', accessor: (q) => q.name, kind: 'identifier', priority: 'essential', sortKey: 'name' },
  { id: 'address', header: 'Address', accessor: (q) => q.address, kind: 'identifier', priority: 'high' },
  {
    id: 'state',
    header: 'State',
    accessor: (q) => q.state,
    cell: (q) => <StatusBadge tone={TONES[q.state]}>{q.state}</StatusBadge>,
    kind: 'status',
    priority: 'high',
    badge: true,
  },
  { id: 'depth', header: 'Depth', accessor: (q) => q.depth, kind: 'number', priority: 'essential', sortKey: 'depth' },
  { id: 'updated', header: 'Updated', accessor: (q) => q.updated, kind: 'time', priority: 'low' },
];
const rowKey = (queue: Queue) => queue.name;

function Stack({ children }: Readonly<{ children: ReactNode }>) {
  return <div className={classes.stack}>{children}</div>;
}

function Wrap({ children }: Readonly<{ children: ReactNode }>) {
  return <div className={classes.row}>{children}</div>;
}

function Narrow({ children }: Readonly<{ children: ReactNode }>) {
  return <div className={classes.narrow}>{children}</div>;
}

const sample = (
  <DescriptionList
    label="Queue"
    items={[
      { term: 'Name', value: 'ORDERS' },
      { term: 'Address', value: 'orders.eu-west' },
      { term: 'Routing type', value: 'ANYCAST' },
    ]}
  />
);

function PagerDemo({ total, start = 1 }: Readonly<{ total: number; start?: number }>) {
  const [page, setPage] = useState(start);
  return <Pager page={page} pageSize={25} total={total} onChange={setPage} label="queues" />;
}

function DialogDemo(props: Readonly<Partial<ConfirmDialogProps>>) {
  const [opened, setOpened] = useState(true);
  return (
    <>
      <Button variant="default" onClick={() => setOpened(true)}>
        Open the dialog
      </Button>
      <ConfirmDialog
        title="Purge queue ORDERS"
        consequence="This removes 12 400 messages from ORDERS on 2 nodes. They cannot be recovered."
        confirmLabel="Purge 12 400 messages"
        {...props}
        opened={opened}
        onClose={() => setOpened(false)}
        onConfirm={() => setOpened(false)}
      />
    </>
  );
}

function MenuDemo({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <div className={classes.menuFrame}>
      {/* A specimen: Mantine's focus placeholder, a tabindex child with no role, is axe-invalid inside role=menu. */}
      <Menu opened withinPortal={false} position="bottom-start">
        <Menu.Target>
          <Button variant="default">Actions for ORDERS</Button>
        </Menu.Target>
        <Menu.Dropdown>{children}</Menu.Dropdown>
      </Menu>
    </div>
  );
}

function KindDemo({ disabled = false }: Readonly<{ disabled?: boolean }>) {
  const [kind, setKind] = useState<'queue' | 'topic'>('queue');
  return (
    <KindField
      label="Kind"
      value={kind}
      onChange={setKind}
      disabled={disabled}
      data={[
        { value: 'queue', label: 'Queue' },
        { value: 'topic', label: 'Topic' },
      ]}
    />
  );
}

const grid = (props: Partial<Parameters<typeof DataTable<Queue>>[0]> = {}) => (
  <DataTable<Queue>
    label="Queues"
    columns={GRID_COLUMNS}
    data={QUEUES}
    rowKey={rowKey}
    height={{ maxRows: 8 }}
    empty={null}
    {...(props as object)}
  />
);

const noQueues = (
  <EmptyState
    kind="empty"
    title="No queues"
    description="A queue holds messages until a consumer takes them. Nothing has declared one on this cluster yet."
    action={<Button>Create a queue</Button>}
  />
);

export const UI_DEMOS = {
  tokens: {
    'colour-ramps': () => <TokenSection section="colour-ramps" />,
    surfaces: () => <TokenSection section="surfaces" />,
    tones: () => <TokenSection section="tones" />,
    type: () => <TokenSection section="type" />,
    spacing: () => <TokenSection section="spacing" />,
    edges: () => <TokenSection section="edges" />,
    icons: () => <TokenSection section="icons" />,
    motion: () => <TokenSection section="motion" />,
    charts: () => <TokenSection section="charts" />,
  },
  buttons: {
    variants: () => (
      <Wrap>
        <Button>Primary</Button>
        <Button variant="default">Default</Button>
        <Button variant="light">Light</Button>
        <Button variant="subtle">Subtle</Button>
        <Button variant="danger" leftSection={<IconTrash aria-hidden="true" />}>
          Delete queue
        </Button>
      </Wrap>
    ),
    sizes: () => (
      <Wrap>
        <Button size="compact-xs" variant="default">
          Compact
        </Button>
        <Button size="xs" variant="default">
          Extra small
        </Button>
        <Button size="sm" variant="default">
          Small
        </Button>
        <Button variant="default">Default size</Button>
      </Wrap>
    ),
    'disabled-and-loading': () => (
      <Wrap>
        <Button disabled>Disabled</Button>
        <Button variant="default" disabled>
          Disabled
        </Button>
        <Button loading>Saving</Button>
        <Button variant="danger" disabled>
          Delete queue
        </Button>
      </Wrap>
    ),
  },
  inputs: {
    default: () => (
      <Narrow>
        <Stack>
          <TextInput label="Name" description="Letters, digits and dots." defaultValue="orders.eu-west" />
          <NativeSelect label="Routing type" data={['ANYCAST', 'MULTICAST']} />
          <NumberInput label="Max consumers" defaultValue={10} />
          <Textarea label="Description" defaultValue="Order events." />
        </Stack>
      </Narrow>
    ),
    'with-error': () => (
      <Narrow>
        <Stack>
          <TextInput label="Name" error="Name must not be blank." defaultValue="" />
          <NumberInput label="Max consumers" error="Must be at most 65 535." defaultValue={70000} />
        </Stack>
      </Narrow>
    ),
    disabled: () => (
      <Narrow>
        <Stack>
          <TextInput label="Name" defaultValue="orders.eu-west" disabled />
          <NativeSelect label="Routing type" data={['ANYCAST']} disabled />
        </Stack>
      </Narrow>
    ),
    choices: () => (
      <Stack>
        <Checkbox label="Durable" defaultChecked />
        <Checkbox label="Exclusive" />
        <Switch label="Auto-delete" />
        <Radio.Group label="Delivery" defaultValue="all">
          <Group mt="xs">
            <Radio value="all" label="All" />
            <Radio value="last" label="Last value" />
          </Group>
        </Radio.Group>
      </Stack>
    ),
  },
  'field-row': {
    default: () => (
      <FieldRow>
        <TextInput label="Username" defaultValue="operator" />
        <TextInput label="Password" type="password" defaultValue="correct horse" />
        <Button>Sign in</Button>
      </FieldRow>
    ),
    'with-error': () => (
      <FieldRow>
        <TextInput label="Username" defaultValue="operator" />
        <TextInput label="Password" type="password" error="Enter the password." />
        <Button>Sign in</Button>
      </FieldRow>
    ),
  },
  'kind-field': {
    default: () => <KindDemo />,
    disabled: () => <KindDemo disabled />,
  },
  page: {
    default: () => (
      <Page>
        <Section title="First section">{sample}</Section>
        <Section title="Second section">{sample}</Section>
      </Page>
    ),
  },
  'page-header': {
    default: () => (
      <PageHeader title="Queues" description="Every queue on this cluster, with its backlog and consumers." />
    ),
    'meta-and-actions': () => (
      <PageHeader
        title="Queue ORDERS"
        meta={<StatusBadge>Running</StatusBadge>}
        description="Declared on 2 nodes. Messages wait here until a consumer takes them."
        actions={
          <>
            <Button variant="default">Pause</Button>
            <Button variant="danger">Purge</Button>
          </>
        }
      />
    ),
  },
  section: {
    plain: () => (
      <Section title="Properties" description="What is configured on this queue.">
        {sample}
      </Section>
    ),
    card: () => (
      <Section title="Properties" variant="card">
        {sample}
      </Section>
    ),
    nested: () => (
      <Section title="Queue ORDERS">
        <Section title="Properties" headingLevel={3}>
          {sample}
        </Section>
      </Section>
    ),
    'with-actions': () => (
      <Section title="Properties" variant="card" actions={<Button variant="default">Edit</Button>}>
        {sample}
      </Section>
    ),
  },
  toolbar: {
    default: () => (
      <Toolbar
        label="Queue filters"
        start={<TextInput aria-label="Filter queues" placeholder="Filter by name" />}
        end={<Button variant="default">Refresh</Button>}
      />
    ),
    'arrow-navigation': () => (
      <Toolbar
        label="Message actions"
        arrowNavigation
        start={
          <>
            <Button variant="default">Move</Button>
            <Button variant="default">Copy</Button>
            <Button variant="default">Export</Button>
          </>
        }
        end={<Button variant="default">Refresh</Button>}
      />
    ),
  },
  'description-list': {
    default: () => sample,
    'with-hint': () => (
      <DescriptionList
        label="Queue"
        items={[
          { term: 'Name', value: 'ORDERS', hint: 'Cannot be renamed.' },
          { term: 'Retention', value: '7 days', hint: 'Set by the address setting orders.#' },
        ]}
      />
    ),
    'two-columns': () => (
      <DescriptionList
        label="Queue"
        columns={2}
        items={[
          { term: 'Name', value: 'ORDERS' },
          { term: 'Address', value: 'orders.eu-west' },
          { term: 'Durable', value: 'Yes' },
          { term: 'Consumers', value: '4' },
        ]}
      />
    ),
    'one-line': () => (
      <DescriptionList
        label="Queue"
        oneLine
        items={[
          { term: 'Address', value: 'orders.eu-west.fulfilment.warehouse-04.priority.high.retry.dead-letter' },
          { term: 'Name', value: 'ORDERS' },
        ]}
      />
    ),
  },
  'list-rows': {
    default: () => (
      <Rows label="Teams">
        <Row title="Platform" facts="4 members, 12 queues" action={<Button variant="default">Open</Button>} />
        <Row title="Payments" facts="9 members, 31 queues" action={<Button variant="default">Open</Button>} />
      </Rows>
    ),
    bounded: () => (
      <Rows label="Teams" bounded blockSize="8rem">
        {Array.from({ length: 12 }, (_, i) => (
          <Row key={i} title={`Team ${i + 1}`} facts="3 members" action={<Button variant="default">Open</Button>} />
        ))}
      </Rows>
    ),
  },
  stat: {
    default: () => <Stat label="Messages waiting" value="12 400" />,
    'with-unit': () => <Stat label="Throughput" value="1 204" unit="msg/s" />,
    zero: () => <Stat label="Dead letters" value={0} />,
    unavailable: () => (
      <Stat label="Messages waiting" value={null} unavailableReason="The broker did not report a depth." />
    ),
    loading: () => <Stat label="Messages waiting" value="12 400" loading />,
  },
  'status-badge': {
    tones: () => (
      <Wrap>
        <StatusBadge>Running</StatusBadge>
        <StatusBadge tone="info">Syncing</StatusBadge>
        <StatusBadge tone="warning">Degraded</StatusBadge>
        <StatusBadge tone="danger">Stopped</StatusBadge>
      </Wrap>
    ),
  },
  'backlog-cell': {
    exact: () => (
      <BacklogCell backlog={{ value: 42, accuracy: 'EXACT', reason: null, breakdown: false }} subject="ORDERS" />
    ),
    estimate: () => (
      <BacklogCell
        backlog={{
          value: 12400,
          accuracy: 'ESTIMATE',
          reason: 'Two partitions have no committed offset.',
          breakdown: true,
        }}
        subject="ORDERS"
        onBreakdown={noop}
      />
    ),
    unavailable: () => (
      <BacklogCell
        backlog={{ value: null, accuracy: 'UNAVAILABLE', reason: 'The broker did not answer.', breakdown: false }}
        subject="ORDERS"
      />
    ),
  },
  'redacted-value': {
    masked: () => (
      <GovernedValue
        value="***"
        redactions={[
          {
            location: 'header',
            path: 'authorization',
            dataClass: 'credential',
            label: 'credential',
            action: 'MASK',
            clear: false,
          },
        ]}
      />
    ),
    dropped: () => (
      <RedactionMarks
        redactions={[
          {
            location: 'header',
            path: 'token',
            dataClass: 'credential',
            label: 'credential',
            action: 'DROP',
            clear: false,
          },
        ]}
      />
    ),
    shown: () => (
      <GovernedValue
        value="4111 1111 1111 1111"
        redactions={[
          { location: 'body', path: '$.card', dataClass: 'card', label: 'card number', action: 'MASK', clear: true },
        ]}
      />
    ),
    withheld: () => (
      <WithheldNotice
        withheld={[
          {
            location: 'body',
            reason: 'The body is larger than the display limit.',
            settingKey: 'messages.display.max-bytes',
          },
        ]}
      />
    ),
  },
  'data-table': {
    grid: () => grid(),
    'grid-loading': () => grid({ data: [], loading: true }),
    'grid-empty': () => grid({ data: [], empty: noQueues }),
    'grid-filtered-empty': () =>
      grid({
        data: [],
        empty: <EmptyState kind="filtered" title="No queues match" onClearFilters={noop} />,
      }),
    'grid-error': () =>
      grid({
        data: [],
        error: <ErrorState error={new TypeError('Failed to fetch')} onRetry={noop} />,
      }),
    static: () => grid({ variant: 'static', caption: 'Queues on this cluster' }),
    'static-empty': () => grid({ variant: 'static', data: [], empty: noQueues }),
  },
  pager: {
    'first-page': () => <PagerDemo total={140} />,
    'middle-page': () => <PagerDemo total={140} start={3} />,
    'single-page': () => <PagerDemo total={14} />,
    empty: () => <PagerDemo total={0} />,
  },
  'node-outcome-summary': {
    preview: () => <NodeOutcomeSummary outcome={PREVIEW} destructive />,
    partial: () => <NodeOutcomeSummary outcome={PARTIAL} destructive />,
    failed: () => <NodeOutcomeSummary outcome={FAILED} destructive />,
  },
  'code-editor': {
    yaml: () => (
      <CodeEditor
        label="Flow definition"
        language="yaml"
        value={'name: orders\nsteps:\n  - call: reserve\n'}
        onChange={noop}
      />
    ),
    'json-diagnostics': () => (
      <CodeEditor
        label="Message body"
        language="json"
        value={'{ "id": 12, }'}
        onChange={noop}
        diagnostics={[{ line: 1, column: 12, severity: 'error', message: 'Trailing comma is not allowed.' }]}
      />
    ),
    'read-only': () => <CodeEditor label="Applied configuration" language="json" value={'{ "durable": true }'} />,
  },
  'diagram-view': {
    default: () => <DiagramView nodes={DIAGRAM_NODES} edges={DIAGRAM_EDGES} aria-label="Flow orders" height="24rem" />,
    'node-states': () => (
      <DiagramView
        nodes={DIAGRAM_NODES.map((node, i) => ({
          ...node,
          ...(i === 2
            ? { state: 'error' as const, reason: 'Choose a connection.' }
            : i === 1
              ? { state: 'warning' as const, reason: 'Slow in the last hour.' }
              : {}),
        }))}
        edges={DIAGRAM_EDGES}
        aria-label="Flow orders with problems"
        height="24rem"
      />
    ),
    selected: () => (
      <DiagramView
        nodes={DIAGRAM_NODES}
        edges={DIAGRAM_EDGES}
        selectedId="a"
        onSelect={noop}
        aria-label="Flow orders"
        height="24rem"
      />
    ),
  },
  'empty-state': {
    empty: () => noQueues,
    'filtered-empty': () => <EmptyState kind="filtered" title="No queues match" onClearFilters={noop} />,
    unreachable: () => (
      <EmptyState kind="unreachable" title="Some queues may be missing" nodes={['broker-2', 'broker-3']} />
    ),
  },
  'error-state': {
    block: () => <ErrorState error={new TypeError('Failed to fetch')} onRetry={noop} />,
    inline: () => <ErrorState error={new TypeError('Failed to fetch')} onRetry={noop} variant="inline" />,
    fields: () => (
      <ErrorState
        error={{
          status: 422,
          problem: {},
          fieldErrors: [
            { field: 'name', message: 'must not be blank' },
            { field: 'port', message: 'must be at most 65535' },
          ],
        }}
      />
    ),
    'no-retry': () => <ErrorState error={{ status: 403, problem: {} }} onRetry={noop} />,
  },
  'loading-state': {
    block: () => <LoadingState label="Loading queues" blockSize="8rem" />,
    inline: () => <LoadingState label="Loading queues" variant="inline" />,
  },
  notice: {
    neutral: () => <Notice title="Read first">Messages are kept for seven days.</Notice>,
    info: () => (
      <Notice tone="info" title="Syncing">
        The backup is catching up with the live broker.
      </Notice>
    ),
    warning: () => (
      <Notice tone="warning" title="Degraded">
        One of three nodes did not answer.
      </Notice>
    ),
    danger: () => (
      <Notice tone="danger" title="Split brain">
        Two nodes in one pair both claim to be live.
      </Notice>
    ),
    'with-action': () => (
      <Notice tone="warning" title="Out of date" action={<Button variant="default">Review</Button>}>
        This list was read two minutes ago.
      </Notice>
    ),
  },
  'identity-basis-note': { configuration: () => <IdentityBasisNote basis="CONFIGURATION" /> },
  'replica-lag-notice': { lagging: () => <ReplicaLagNotice mayLag /> },
  'held-request-link': { default: () => <HeldRequestLink id="0192e5a0-0000-7000-8000-000000000000" /> },
  'capability-gate': {
    allowed: () => (
      <CapabilityGate verdict={{ kind: 'allowed', uncertain: false }}>
        <Button>Apply setting</Button>
      </CapabilityGate>
    ),
    blocked: () => (
      <CapabilityGate verdict={BLOCKED} what="applying this setting">
        <Button disabled>Apply setting</Button>
      </CapabilityGate>
    ),
    'blocked-with-snippet': () => (
      <CapabilityGate verdict={{ ...BLOCKED, snippet: CAPABILITY_SNIPPET }} what="applying this setting">
        <Button disabled>Apply setting</Button>
      </CapabilityGate>
    ),
  },
  'capability-reason': {
    reason: () => <CapabilityReason reason="This connection cannot change settings." />,
    'with-snippet': () => (
      <CapabilityReason reason="This connection cannot change settings." snippet={CAPABILITY_SNIPPET} />
    ),
    'with-command': () => (
      <CapabilityReason
        reason="The broker has no management plugin."
        snippet="rabbitmq-plugins enable rabbitmq_management"
      />
    ),
  },
  'action-menu-item': {
    default: () => (
      <MenuDemo>
        <ActionMenuItem label="Open" onSelect={noop} />
        <ActionMenuItem label="Move messages" onSelect={noop} />
      </MenuDemo>
    ),
    blocked: () => (
      <MenuDemo>
        <ActionMenuItem label="Open" onSelect={noop} />
        <ActionMenuItem label="Purge" verdict={BLOCKED} onSelect={noop} onExplain={noop} />
      </MenuDemo>
    ),
    danger: () => (
      <MenuDemo>
        <ActionMenuItem label="Open" onSelect={noop} />
        <ActionMenuItem label="Delete" tone="danger" icon={<IconTrash aria-hidden="true" />} onSelect={noop} />
      </MenuDemo>
    ),
  },
  'confirm-dialog': {
    default: () => (
      <DialogDemo
        tone="default"
        confirmLabel="Pause ORDERS"
        title="Pause queue ORDERS"
        consequence="Consumers stop receiving messages until it is resumed."
      />
    ),
    danger: () => <DialogDemo tone="danger" />,
    hold: () => <DialogDemo tone="danger" hold />,
    blocked: () => <DialogDemo tone="danger" blocked="You need the purge permission on this cluster." />,
    pending: () => <DialogDemo tone="danger" pending />,
    result: () => <DialogDemo tone="danger" result={<NodeOutcomeSummary outcome={APPLIED} destructive />} />,
  },
  'hold-to-confirm': {
    danger: () => <HoldToConfirm label="Purge 12 400 messages" onConfirm={noop} />,
    default: () => <HoldToConfirm label="Apply to 2 nodes" tone="default" onConfirm={noop} />,
    loading: () => <HoldToConfirm label="Purge 12 400 messages" loading onConfirm={noop} />,
    disabled: () => <HoldToConfirm label="Purge 12 400 messages" disabled onConfirm={noop} />,
  },
} satisfies DemoSet<'ui'>;
