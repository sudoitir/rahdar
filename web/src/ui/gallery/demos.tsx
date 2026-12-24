import { useState, type ReactElement, type ReactNode } from 'react';
import {
  Button,
  Checkbox,
  Group,
  Menu,
  NativeSelect,
  Notification,
  NumberInput,
  Radio,
  Switch,
  Tabs,
  Textarea,
  TextInput,
} from '@mantine/core';
import { IconBroadcast, IconStack2, IconTrash } from '@tabler/icons-react';

import { ActionMenuItem } from '../ActionMenuItem.tsx';
import { BacklogCell } from '../BacklogCell.tsx';
import { ChoiceCards } from '../ChoiceCards.tsx';
import { PermissionGate } from '../PermissionGate.tsx';
import { RemedyBlock } from '../RemedyBlock.tsx';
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
import { ListGapNotice, type ListGap } from '../ListGapNotice.tsx';
import { LoadingState } from '../LoadingState.tsx';
import { NodeOutcomeSummary } from '../NodeOutcomeSummary.tsx';
import { GroupHeader } from '../graph/GroupHeader.tsx';
import { LinkEntry } from '../graph/LinkEntry.tsx';
import { LoadBar } from '../graph/LoadBar.tsx';
import { STATE_ORDER, STATE_SHORT, TONE_WORDS, countsOf, type Tone } from '../graph/state.ts';
import { StateGlyph } from '../graph/StateGlyph.tsx';
import { Tile } from '../graph/Tile.tsx';
import { ToneGlyph } from '../graph/ToneGlyph.tsx';
import { Notice } from '../Notice.tsx';
import { Page } from '../Page.tsx';
import { PageHeader } from '../PageHeader.tsx';
import { Pager } from '../Pager.tsx';
import { GovernedValue, RedactionMarks, WithheldNotice } from '../RedactedValue.tsx';
import { ReplicaLagNotice } from '../ReplicaLagNotice.tsx';
import { Section } from '../Section.tsx';
import { DetailHead } from '../DetailHead.tsx';
import { Lane, LaneAxis, WideLane, type LaneReading } from '../lane/Lane.tsx';
import { NodeGlyph, type NodeState } from '../lane/NodeGlyph.tsx';
import { Split } from '../Split.tsx';
import { ActivityList } from '../overview/ActivityList.tsx';
import { AttentionList, type AttentionRow } from '../overview/AttentionList.tsx';
import { FigureBand } from '../overview/FigureBand.tsx';
import { HealthSummary } from '../overview/HealthSummary.tsx';
import { OverviewSkeleton } from '../overview/OverviewSkeleton.tsx';
import { Sparkline } from '../overview/Sparkline.tsx';
import { Stat } from '../Stat.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import { DataTable, type Column } from '../table/index.ts';
import { TabsRow } from '../TabsRow.tsx';
import { Mark, ToastLine, type ToastMark } from '../ToastParts.tsx';
import { Toolbar } from '../Toolbar.tsx';
import { FieldGroups, FormFoot, WithSide } from '../WithSide.tsx';
import {
  APPLIED,
  BLOCKED,
  CAPABILITY_SNIPPET,
  DIAGRAM_EDGES,
  DIAGRAM_NODES,
  FAILED,
  graphMeasure,
  graphNode,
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

const ATTENTION_ROWS: readonly AttentionRow[] = [
  {
    id: 'offline',
    severity: 'critical',
    subject: 'Partitions offline',
    source: 'Kafka',
    words: '3 partitions of orders have no leader',
    since: 'since 11:58',
    open: { label: 'Open', to: '/design-system' },
  },
  {
    id: 'backlog',
    severity: 'warning',
    subject: 'Backlog over 10,000 messages',
    source: 'Alert',
    words: '12,400 messages waiting for 6 min',
    since: 'since 11:59',
    open: { label: 'Open', to: '/design-system' },
  },
  {
    id: 'stalled',
    severity: 'info',
    subject: 'payments-consumer',
    source: 'Stalled',
    words: 'Consumers connected, not acknowledging',
    since: 'first seen 12:01',
  },
];

const LANE: LaneReading = { waiting: 1204, arriving: 42, leaving: 39.5, exit: 'open', tone: 'quiet' };
const NODE_STATES: readonly (readonly [NodeState, string])[] = [
  ['serving', 'Serving'],
  ['standby', 'Standing by'],
  ['silent', 'No answer'],
];

const RATE = [120, 150, 148, null, 170, 182.5];
const RATE_WORDS = 'Messages added over the last hour: latest 182.5 msg/s, rising, with 1 interval not sampled';

const SAMPLE = [
  graphNode({ id: 'a', name: 'alpha', role: 'Primary', mark: 'live', state: 'Serving' }),
  graphNode({
    id: 'b',
    name: 'alpha-backup',
    role: 'Backup',
    mark: 'standby',
    state: 'Replicating, in sync',
    measures: [],
  }),
];

/** A row of tiles at one tier, with one figure each. */
function TileRow({ tier, chosen = false }: Readonly<{ tier: 'full' | 'compact' | 'cell'; chosen?: boolean }>) {
  return (
    <div className={classes.tileRow} data-tier={tier}>
      {SAMPLE.map((node) => (
        <Tile
          key={node.id}
          node={node}
          tier={tier}
          figure={node.measures[0] ?? null}
          selected={chosen && node.id === 'a'}
          tabStop={false}
          onSelect={noop}
        />
      ))}
    </div>
  );
}

const TILE_STATES = [
  graphNode({ id: 's1', name: 'kafka-a01', mark: 'live', state: 'Serving' }),
  graphNode({ id: 's2', name: 'kafka-a02', mark: 'standby', state: 'Standby', tone: 'ok' }),
  graphNode({ id: 's3', name: 'kafka-a03', mark: 'behind', tone: 'warn', state: 'Behind by 4,210 messages' }),
  graphNode({ id: 's4', name: 'kafka-a04', mark: 'split', tone: 'danger', state: 'Live, split brain' }),
  graphNode({
    id: 's5',
    name: 'kafka-a05',
    mark: 'down',
    tone: 'danger',
    state: 'Not reached',
    measures: [graphMeasure({ key: 'disk', label: 'Disk used', unit: 'ratio', reason: 'The broker did not answer' })],
  }),
  graphNode({
    id: 's6',
    name: 'kafka-a06',
    mark: 'unmanaged',
    tone: 'unknown',
    state: 'No management URL',
    measures: [],
  }),
  graphNode({ id: 's7', name: 'kafka-a07', mark: null, tone: 'unknown', state: 'Not read yet', measures: [] }),
];

/** Every state, in each of the three tiers. */
function TileStates() {
  return (
    <div className={classes.headerStack}>
      {(['full', 'compact', 'cell'] as const).map((tier) => (
        <div key={tier} className={classes.tileRow} data-tier={tier}>
          {TILE_STATES.map((node) => (
            <Tile
              key={node.id}
              node={node}
              tier={tier}
              figure={node.measures[0] ?? null}
              selected={false}
              tabStop={false}
              onSelect={noop}
            />
          ))}
        </div>
      ))}
    </div>
  );
}

function HeaderDemo({ tone, open, words }: Readonly<{ tone: Tone; open: boolean; words: string | null }>) {
  const nodes = [
    ...Array.from({ length: 18 }, () => ({ mark: null, tone: 'ok' as const })),
    { mark: null, tone: 'warn' as const },
    { mark: null, tone: 'danger' as const },
  ];
  const body = 'gallery-group-body-' + tone + (open ? '-open' : '-closed');
  return (
    <div>
      <GroupHeader
        group={{ id: 'rack:az-b', kind: 'rack', label: 'Rack az-b', tone, words, quorum: null }}
        counts={countsOf(tone === 'ok' ? nodes.slice(0, 18) : nodes)}
        nodeCount={tone === 'ok' ? 18 : 20}
        open={open}
        controls={body}
        labelId={'gallery-group-' + tone + '-' + (open ? 'open' : 'closed')}
        summary={['Busiest kafka-b07 · Disk used 67%', 'Version 3.7.0']}
        onToggle={noop}
      />
      {open ? <div id={body} /> : null}
    </div>
  );
}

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

/** A toast as `notify` draws it, standing still in the page. */
function ToastDemo({
  mark,
  tone,
  title,
  children,
}: Readonly<{ mark?: ToastMark; tone: string; title?: string; children: ReactNode }>) {
  return (
    <Notification
      role="status"
      maw="22rem"
      title={title}
      loading={!mark}
      withCloseButton={Boolean(mark)}
      closeButtonProps={{ size: 'sm', 'aria-label': 'Dismiss' }}
      icon={mark ? <Mark of={mark} /> : undefined}
      style={{ '--notification-color': `var(${tone})` }}
    >
      {children}
    </Notification>
  );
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

function CardsDemo() {
  const [kind, setKind] = useState<'queue' | 'topic'>('queue');
  return (
    <ChoiceCards
      label="Kind"
      value={kind}
      onChange={setKind}
      choices={[
        { value: 'queue', label: 'Queue', about: 'One consumer gets each message', icon: <IconStack2 /> },
        { value: 'topic', label: 'Topic', about: 'Every subscriber gets its own', icon: <IconBroadcast /> },
      ]}
    />
  );
}

function SideDemo({ refused = false }: Readonly<{ refused?: boolean }>) {
  return (
    <WithSide sideLabel="What it adds up to" side={<Section title="What it adds up to">{sample}</Section>}>
      <FieldGroups>
        <Section title="What it is">
          <TextInput label="Name" defaultValue="ORDERS" />
        </Section>
        <Section title="Where it is">
          <TextInput label="Address" defaultValue="orders.eu-west" />
        </Section>
      </FieldGroups>
      <FormFoot
        notice={
          refused ? (
            <Notice title="Not created" tone="danger">
              The name is taken.
            </Notice>
          ) : null
        }
      >
        <Button>Create queue</Button>
        <Button variant="default">Cancel</Button>
      </FormFoot>
    </WithSide>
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

const TOPICS_HIDDEN: ListGap = {
  certain: false,
  reason: 'Shows only the topics this account may see',
  grant: 'Describe on every topic',
  snippet:
    "kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --topic '*'",
};
const silent = (node: string): ListGap => ({
  certain: true,
  reason: `${node} did not answer. Its consumers are missing.`,
});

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
  'choice-cards': {
    default: () => <CardsDemo />,
  },
  'with-side': {
    default: () => <SideDemo />,
    refused: () => <SideDemo refused />,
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
  split: {
    closed: () => <Split list={grid({ variant: 'static' })} detail={null} detailLabel="Open queue" onClose={noop} />,
    open: () => (
      <Split
        list={grid({ variant: 'static' })}
        detailLabel="orders.v0"
        onClose={noop}
        detail={
          <>
            <DetailHead
              title="orders.v0"
              meta="Queue, on 2 nodes"
              actions={<Button variant="default">Browse messages</Button>}
              closeLabel="Close orders.v0"
              onClose={noop}
            />
            {sample}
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
    'over-a-table': () => (
      <Page>
        <Toolbar
          label="Queue filters"
          start={<TextInput label="Filter queues" placeholder="Queue name" />}
          primary={<Button>New queue</Button>}
        />
        {grid()}
      </Page>
    ),
  },
  'tabs-row': {
    'over-a-table': () => (
      <Tabs defaultValue="queues">
        <TabsRow>
          <Tabs.Tab value="queues">Queues</Tabs.Tab>
          <Tabs.Tab value="history">History</Tabs.Tab>
        </TabsRow>
        <Tabs.Panel value="queues" pt="var(--as-space-controls)">
          {grid()}
        </Tabs.Panel>
      </Tabs>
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
    across: () => (
      <DescriptionList
        label="Queue"
        across
        items={[
          { term: 'Name', value: 'ORDERS' },
          { term: 'Address', value: 'orders.eu-west' },
          { term: 'Consumers', value: '4', hint: 'On 2 nodes.' },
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
  lane: {
    quiet: () => (
      <div className={classes.stack}>
        <Lane reading={LANE} label="1,204 waiting, 42 a second in, 39.5 out" />
        <Lane
          reading={{ ...LANE, waiting: 5, arriving: 0.2, leaving: 0.2 }}
          label="5 waiting, 0.2 a second in and out"
        />
      </div>
    ),
    trouble: () => (
      <div className={classes.stack}>
        <Lane
          reading={{ ...LANE, waiting: 61_218, arriving: 214.6, leaving: 71.2, tone: 'warning' }}
          label="61,218 waiting, growing by 143 a second"
        />
        <Lane
          reading={{ waiting: 326, arriving: 0.2, leaving: 0, exit: 'cut', tone: 'warning' }}
          label="326 waiting, no consumers"
        />
        <Lane
          reading={{ waiting: 4_200_000, arriving: 900, leaving: 0, exit: 'cut', tone: 'danger' }}
          label="4,200,000 waiting, past the last step of the scale, no consumers"
        />
      </div>
    ),
    paused: () => (
      <Lane reading={{ ...LANE, waiting: 4310, leaving: 0, exit: 'paused' }} label="4,310 waiting, paused" />
    ),
    unknown: () => (
      <div className={classes.stack}>
        <Lane reading={{ ...LANE, waiting: 0 }} label="Nothing waiting, 42 a second in, 39.5 out" />
        <Lane
          reading={{ ...LANE, waiting: null, arriving: null, leaving: null }}
          label="The backlog and the rates are not reported"
        />
      </div>
    ),
    wide: () => (
      <div>
        <WideLane
          reading={{ ...LANE, waiting: 79_896, arriving: 761.5, leaving: 633.8 }}
          part={{ key: 'orders', name: 'orders.v0', waiting: 61_218, tone: 'warning' }}
          holds={[
            { key: 'orders', name: 'orders.v0', waiting: 61_218 },
            { key: 'batch', name: 'settlement.batch', waiting: 8640 },
          ]}
          label="79,896 waiting, 61,218 of them on orders.v0"
          height={40}
          road={96}
        />
        <LaneAxis road={96} />
      </div>
    ),
  },
  'node-glyph': {
    states: () => (
      <div className={classes.row}>
        {NODE_STATES.map(([state, words]) => (
          <span key={state}>
            <NodeGlyph state={state} /> {words}
          </span>
        ))}
      </div>
    ),
  },
  'health-summary': {
    healthy: () => <HealthSummary verdict="Healthy" tone="neutral" facts={['6 of 6 nodes answered']} notes={[]} />,
    degraded: () => (
      <HealthSummary
        verdict="Degraded"
        tone="warning"
        facts={['5 of 6 nodes answered', 'degraded since 11:52 (first seen)']}
        notes={['broker-3 did not answer: connection refused', '14 partitions under-replicated']}
        notesMore={2}
        action={{ label: 'Open Topology', to: '/design-system' }}
      />
    ),
    unreachable: () => (
      <HealthSummary
        verdict="Unreachable"
        tone="danger"
        facts={['0 of 6 nodes answered', 'last answered 11:40']}
        notes={['No node answered the last read.']}
        action={{ label: 'Open Topology', to: '/design-system' }}
      />
    ),
    stale: () => (
      <HealthSummary
        verdict="Degraded"
        tone="warning"
        facts={['4 of 6 nodes answered']}
        notes={[]}
        freshness="Figures last read 4 min ago."
      />
    ),
    loading: () => <HealthSummary verdict="" tone="neutral" facts={[]} notes={[]} loading />,
  },
  'attention-list': {
    rows: () => <AttentionList rows={ATTENTION_ROWS} complete notes={[]} />,
    more: () => (
      <AttentionList
        rows={ATTENTION_ROWS}
        more={4}
        complete={false}
        notes={['Not shown: Alerts need alert:read on this cluster.']}
      />
    ),
    'empty-complete': () => <AttentionList rows={[]} complete notes={[]} />,
    'empty-incomplete': () => (
      <AttentionList rows={[]} complete={false} notes={['Alerts did not answer within 1.5 s.']} />
    ),
    loading: () => <AttentionList rows={[]} complete notes={[]} loading />,
  },
  'figure-band': {
    exact: () => (
      <FigureBand
        label="Key figures"
        figures={[
          { key: 'nodes', label: 'Nodes answered', value: '5 of 6', state: 'exact' },
          {
            key: 'waiting',
            label: 'Messages waiting',
            value: '12,400',
            atLeast: true,
            state: 'estimate',
            reason: '2 subscriptions did not report.',
          },
          { key: 'consumers', label: 'Consumers', value: '42', state: 'exact' },
          { key: 'dead', label: 'Dead letters', value: '0', state: 'exact' },
        ]}
      />
    ),
    absent: () => (
      <FigureBand
        label="Key figures"
        figures={[
          {
            key: 'flight',
            label: 'In flight',
            value: null,
            state: 'not-reported',
            reason: 'RabbitMQ does not report it.',
          },
          {
            key: 'alerts',
            label: 'Firing alerts',
            value: null,
            state: 'withheld',
            reason: 'Needs alert:read on this cluster.',
          },
          {
            key: 'waiting',
            label: 'Messages waiting',
            value: null,
            state: 'unavailable',
            reason: 'No node has answered, so nothing current can be read.',
          },
        ]}
      />
    ),
    trend: () => (
      <FigureBand
        label="Key figures"
        figures={[
          { key: 'consumers', label: 'Consumers', value: '42', state: 'exact' },
          {
            key: 'rate',
            label: 'Messages added',
            value: '182.5',
            unit: 'msg/s',
            state: 'exact',
            spark: { values: RATE, description: RATE_WORDS },
            detail: 'last hour',
          },
          {
            key: 'few',
            label: 'Messages removed',
            value: '3',
            state: 'exact',
            spark: { values: [3, null], description: 'Messages removed' },
            detail: 'last hour',
          },
        ]}
      />
    ),
    tones: () => (
      <FigureBand
        label="Key figures"
        figures={[
          { key: 'ok', label: 'Nodes answered', value: '6 of 6', state: 'exact', tone: 'ok' },
          { key: 'warn', label: 'Under-replicated', value: '14', state: 'exact', tone: 'warn' },
          { key: 'danger', label: 'Offline partitions', value: '3', state: 'exact', tone: 'danger' },
        ]}
      />
    ),
    links: () => (
      <FigureBand
        label="Key figures"
        figures={[
          {
            key: 'dead',
            label: 'Dead letters',
            value: '12',
            state: 'exact',
            link: { label: 'Dead letters', to: '/design-system' },
          },
          { key: 'topics', label: 'Topics', value: '38', state: 'exact' },
        ]}
      />
    ),
    loading: () => (
      <FigureBand
        label="Key figures"
        loading
        figures={[
          { key: 'a', label: 'Messages waiting', value: null, state: 'exact' },
          { key: 'b', label: 'Consumers', value: null, state: 'exact' },
        ]}
      />
    ),
  },
  sparkline: {
    default: () => <Sparkline values={[120, 150, 148, 160, 170, 182.5]} description="Latest 182.5, rising" />,
    gaps: () => <Sparkline values={RATE} description={RATE_WORDS} />,
    'too-few': () => (
      <>
        <Sparkline values={[3, null]} description="Latest 3" />
        <p>Fewer than two samples so far.</p>
      </>
    ),
  },
  'activity-list': {
    default: () => (
      <ActivityList
        rows={[
          {
            id: 'purge',
            at: '12:03',
            atTitle: '19 Dec 2026, 12:03 UTC',
            kind: 'Change',
            words: 'Purged orders.dlq',
            actor: 'maryam',
            outcome: { words: 'Failed', tone: 'danger' },
            open: { label: 'Open', to: '/design-system' },
          },
          {
            id: 'alert',
            at: '11:58',
            atTitle: '19 Dec 2026, 11:58 UTC',
            kind: 'Alert fired',
            words: 'Partitions offline',
          },
          {
            id: 'move',
            at: '18 Dec 23:40',
            atTitle: '18 Dec 2026, 23:40 UTC',
            kind: 'Change',
            words: 'Moved 120 messages to orders',
            actor: 'omid',
            outcome: { words: 'Succeeded', tone: 'neutral' },
          },
        ]}
        notes={[]}
        links={[
          { label: 'All changes in Audit', to: '/design-system' },
          { label: 'All broker events', to: '/design-system' },
        ]}
      />
    ),
    empty: () => <ActivityList rows={[]} notes={[]} links={[]} />,
    notes: () => <ActivityList rows={[]} notes={['Broker events did not answer within 1.5 s.']} links={[]} />,
    loading: () => <ActivityList rows={[]} notes={[]} links={[]} loading />,
  },
  'overview-skeleton': {
    default: () => <OverviewSkeleton />,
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
  'state-glyph': {
    kinds: () => (
      <div className={classes.glyphRow}>
        {STATE_ORDER.map((kind) => (
          <span key={kind} className={classes.glyphItem}>
            <StateGlyph kind={kind} />
            {STATE_SHORT[kind]}
          </span>
        ))}
      </div>
    ),
    scales: () => (
      <div className={classes.glyphRow}>
        {(['sm', 'md', 'lg'] as const).map((scale) => (
          <span key={scale} className={classes.glyphItem}>
            <StateGlyph kind="behind" scale={scale} />
            behind, {scale}
          </span>
        ))}
      </div>
    ),
  },
  'tone-glyph': {
    tones: () => (
      <div className={classes.glyphRow}>
        {(['ok', 'warn', 'danger', 'unknown'] as const).map((tone) => (
          <span key={tone} className={classes.glyphItem}>
            <ToneGlyph tone={tone} />
            {TONE_WORDS[tone]}
          </span>
        ))}
      </div>
    ),
  },
  'load-bar': {
    reported: () => (
      <LoadBar
        variant="tile"
        measure={graphMeasure({ key: 'memory', label: 'Memory', value: 2.1e9, limit: 4e9, unit: 'bytes' })}
      />
    ),
    'not-reported': () => (
      <LoadBar
        variant="tile"
        measure={graphMeasure({
          key: 'memory',
          label: 'Memory',
          limit: 4e9,
          unit: 'bytes',
          reason: 'Standby: not serving',
        })}
      />
    ),
    'over-limit': () => (
      <LoadBar
        variant="tile"
        measure={graphMeasure({ key: 'memory', label: 'Memory', value: 3.5e9, limit: 3.2e9, unit: 'bytes' })}
      />
    ),
    'at-least': () => (
      <LoadBar
        variant="panel"
        measure={graphMeasure({ key: 'leaders', label: 'Topics', value: 2000, atLeast: true })}
      />
    ),
    floor: () => (
      <LoadBar
        variant="panel"
        measure={graphMeasure({
          key: 'disk',
          label: 'Disk free',
          value: 2e7,
          limit: 5e7,
          limitKind: 'floor',
          unit: 'bytes',
        })}
      />
    ),
    cell: () => (
      <div className={classes.cellBox}>
        <LoadBar
          variant="cell"
          measure={graphMeasure({ key: 'disk', label: 'Disk used', value: 0.42, unit: 'ratio' })}
        />
      </div>
    ),
  },
  tile: {
    full: () => <TileRow tier="full" />,
    compact: () => <TileRow tier="compact" />,
    cell: () => <TileRow tier="cell" />,
    states: () => <TileStates />,
    chosen: () => <TileRow tier="full" chosen />,
  },
  'group-header': {
    open: () => <HeaderDemo tone="danger" open words="1 broker down, 1 with copies out of sync" />,
    collapsed: () => <HeaderDemo tone="ok" open={false} words={null} />,
    tones: () => (
      <div className={classes.headerStack}>
        {(['ok', 'warn', 'danger', 'unknown'] as const).map((tone) => (
          <HeaderDemo
            key={tone}
            tone={tone}
            open
            words={tone === 'ok' ? null : 'replication state unknown: kafka-b07 not reached'}
          />
        ))}
      </div>
    ),
  },
  'link-entry': {
    tones: () => (
      <div className={classes.headerStack}>
        <LinkEntry tone="ok" directed={false} words="in sync" count={40} broken={false} from="broker-1" to="broker-2" />
        <LinkEntry
          tone="warn"
          directed={false}
          words="out of sync"
          count={3}
          broken={false}
          from="broker-1"
          to="broker-2"
        />
        <LinkEntry tone="danger" directed={false} words="offline" broken from="broker-1" to="broker-3" />
        <LinkEntry
          tone="unknown"
          directed
          words="state not read"
          broken={false}
          from="rabbit@r2"
          to="eu.example.com:5672"
        />
      </div>
    ),
    broken: () => (
      <LinkEntry tone="danger" directed words="partitioned from each other" broken from="rabbit@r1" to="rabbit@r3" />
    ),
    counted: () => (
      <LinkEntry
        tone="ok"
        directed
        words="federation running"
        count={1200}
        broken={false}
        from="eu.example.com:5672"
        to="rabbit@r2"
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
  toast: {
    running: () => <ToastDemo tone="--as-accent">Deleting queue &quot;orders&quot;…</ToastDemo>,
    done: () => (
      <ToastDemo mark="ok" tone="--as-ok">
        Deleted queue &quot;orders&quot;
      </ToastDemo>
    ),
    undo: () => (
      <ToastDemo mark="ok" tone="--as-ok">
        <ToastLine text="Showing 14:00 to 14:20." label="Undo" onAct={noop} />
      </ToastDemo>
    ),
    failed: () => (
      <ToastDemo mark="danger" tone="--as-danger" title='Could not delete queue "orders"'>
        Node a2 refused the request. Check the node and try again.
      </ToastDemo>
    ),
    partial: () => (
      <ToastDemo mark="warning" tone="--as-warning" title='Deleted queue "orders" on 2 of 3 nodes'>
        Retry on node a3.
      </ToastDemo>
    ),
    notice: () => (
      <ToastDemo mark="info" tone="--as-accent" title="Plugins changed">
        <ToastLine text="Reload to see the change." label="Reload" onAct={noop} />
      </ToastDemo>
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
  'list-gap-notice': {
    info: () => <ListGapNotice gaps={[TOPICS_HIDDEN]} />,
    grant: () => <ListGapNotice gaps={[TOPICS_HIDDEN]} open action={<Button size="xs">Check again</Button>} />,
    warning: () => <ListGapNotice gaps={[silent('broker-2')]} />,
    many: () => <ListGapNotice gaps={['broker-2', 'broker-3', 'broker-4', 'broker-5', 'broker-6'].map(silent)} />,
  },
  'identity-basis-note': { configuration: () => <IdentityBasisNote basis="CONFIGURATION" /> },
  'replica-lag-notice': { lagging: () => <ReplicaLagNotice mayLag /> },
  'held-request-link': { default: () => <HeldRequestLink id="0192e5a0-0000-7000-8000-000000000000" /> },
  'permission-gate': {
    allowed: () => (
      <PermissionGate verdict={{ kind: 'allowed', uncertain: false }}>
        <Button>Apply setting</Button>
      </PermissionGate>
    ),
    blocked: () => (
      <PermissionGate verdict={BLOCKED} what="applying this setting">
        <Button disabled>Apply setting</Button>
      </PermissionGate>
    ),
  },
  'remedy-block': {
    version: () => (
      <RemedyBlock
        remedy={{ kind: 'VERSION', text: 'Upgrade every node to Kafka 3.0 or later.', targetVersion: '3.0' }}
      />
    ),
    snippet: () => (
      <RemedyBlock
        remedy={{
          kind: 'CONFIGURATION',
          text: 'Add this to broker.xml.',
          snippet: CAPABILITY_SNIPPET,
          mediaType: 'application/xml',
        }}
      />
    ),
    redacted: () => <RemedyBlock remedy={{ kind: 'CONFIGURATION', text: '' }} redacted />,
    none: () => <RemedyBlock remedy={null} />,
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
