import type { GraphEdge, GraphGroup, GraphMeasure, GraphNode, TopologyGraph } from '../features/clusters/api.ts';

/**
 * Typed topology reads for every system and every state the screen draws. They stand in for the server's
 * adapters in tests, and state what each adapter has to emit: the ids, groups, marks, measures, facts and
 * words a screen reads. Every field is present; an absent value is null.
 */

const GIB = 1024 ** 3;
const AT = '2026-12-01T03:00:00Z';

export function measure(over: Partial<GraphMeasure> & Pick<GraphMeasure, 'key' | 'label'>): GraphMeasure {
  return { value: null, limit: null, limitKind: 'ceiling', unit: 'count', atLeast: false, reason: null, ...over };
}

export function node(over: Partial<GraphNode> & Pick<GraphNode, 'id' | 'name'>): GraphNode {
  return {
    kind: 'broker',
    role: 'Broker',
    groupIds: [],
    mark: null,
    tone: 'ok',
    state: 'Serving',
    reason: null,
    measures: [],
    facts: [],
    links: [],
    actions: [],
    endpointIds: [],
    ...over,
  };
}

export function edge(over: Partial<GraphEdge> & Pick<GraphEdge, 'from' | 'to' | 'kind'>): GraphEdge {
  return {
    id: `${over.kind}:${over.from}|${over.to}`,
    tone: 'ok',
    words: 'in step',
    count: null,
    broken: false,
    directed: false,
    ...over,
  };
}

const group = (over: Partial<GraphGroup> & Pick<GraphGroup, 'id' | 'kind' | 'label'>): GraphGroup => ({
  tone: 'ok',
  words: null,
  quorum: null,
  ...over,
});

export function graph(over: Partial<TopologyGraph> & Pick<TopologyGraph, 'system'>): TopologyGraph {
  const nodes = over.nodes ?? [];
  return {
    observedAt: AT,
    signature: nodes.map((n) => `${n.id}=${n.state}`).join('|'),
    complete: true,
    incompleteReason: null,
    notes: [],
    withheld: [],
    strip: { tone: 'ok', answered: nodes.length, total: nodes.length, items: [] },
    columns: [],
    groups: [],
    nodes,
    edges: [],
    omittedEdges: 0,
    attention: [],
    ...over,
  };
}

const fact = (key: string, label: string, value: string | null, over: Partial<GraphNode['facts'][number]> = {}) => ({
  key,
  label,
  value,
  sort: value,
  kind: 'text' as const,
  hint: null,
  ...over,
});

/** The columns an Artemis table twin states. */
const ARTEMIS_COLUMNS: TopologyGraph['columns'] = [
  { key: 'version', label: 'Version', kind: 'status', priority: 'low' },
  { key: 'address', label: 'Address', kind: 'code', priority: 'low' },
  { key: 'lastSeen', label: 'Last seen', kind: 'time', priority: 'low' },
  { key: 'nodeId', label: 'Node ID', kind: 'identifier', priority: 'low' },
];

/** A node that answered and is not serving reports no memory, disk or connections: the system says why. */
const STANDBY = 'Standby: not serving';

function artemisNode(id: string, name: string, over: Partial<GraphNode>): GraphNode {
  const idle = over.mark === 'standby' || over.mark === 'behind';
  return node({
    id: `artemis:broker:${id}`,
    name,
    groupIds: ['pair:NID-A'],
    endpointIds: [id],
    measures: [
      measure(
        idle
          ? { key: 'memory', label: 'Memory', limit: 4 * GIB, unit: 'bytes', reason: STANDBY }
          : { key: 'memory', label: 'Memory', value: 2.1 * GIB, limit: 4 * GIB, unit: 'bytes' },
      ),
      measure(
        idle
          ? { key: 'disk', label: 'Disk used', unit: 'ratio', reason: STANDBY }
          : { key: 'disk', label: 'Disk used', value: 0.42, unit: 'ratio' },
      ),
      measure(
        idle
          ? { key: 'connections', label: 'Connections', reason: STANDBY }
          : { key: 'connections', label: 'Connections', value: 128, unit: 'count' },
      ),
      measure({ key: 'uptime', label: 'Uptime', value: 190_000, unit: 'seconds' }),
    ],
    facts: [
      fact('version', 'Version', '2.44.0', { kind: 'status' }),
      fact('address', 'Address', `${name}:61616`, { kind: 'code' }),
      fact('lastSeen', 'Last seen', '3 seconds ago', { sort: Date.parse(AT), kind: 'time' }),
      fact('nodeId', 'Node ID', 'NID-A', { kind: 'identifier' }),
    ],
    links: [{ label: 'Configuration', path: 'configuration' }],
    ...over,
  });
}

const PAIR_A = group({ id: 'pair:NID-A', kind: 'pair', label: 'Node NID-A', words: 'alpha is serving' });
const PAIR_B = group({ id: 'pair:NID-B', kind: 'pair', label: 'Node NID-B', words: 'bravo is serving' });

/** Two healthy pairs. */
export const ARTEMIS_HEALTHY = graph({
  system: 'artemis',
  columns: ARTEMIS_COLUMNS,
  groups: [PAIR_A, PAIR_B],
  nodes: [
    artemisNode('a1', 'alpha', { role: 'Primary', mark: 'live', state: 'Live, serving' }),
    artemisNode('a2', 'alpha-backup', { role: 'Backup', mark: 'standby', state: 'Standby, in sync' }),
    artemisNode('b1', 'bravo', { role: 'Primary', mark: 'live', state: 'Live, serving', groupIds: ['pair:NID-B'] }),
    artemisNode('b2', 'bravo-backup', {
      role: 'Backup',
      mark: 'standby',
      state: 'Standby, in sync',
      groupIds: ['pair:NID-B'],
    }),
  ],
  edges: [
    edge({
      from: 'artemis:broker:a1',
      to: 'artemis:broker:a2',
      kind: 'replication',
      words: 'replicating',
      directed: true,
    }),
    edge({
      from: 'artemis:broker:b1',
      to: 'artemis:broker:b2',
      kind: 'replication',
      words: 'replicating',
      directed: true,
    }),
  ],
  strip: {
    tone: 'ok',
    answered: 4,
    total: 4,
    items: [
      { key: 'pairs', label: 'Pairs serving', value: 2, unit: 'count', atLeast: false, tone: 'ok', reason: null },
    ],
  },
});

/** A backup whose replication is behind, and an unmanaged node that carries the way to give it a URL. */
export const ARTEMIS_BEHIND = graph({
  ...ARTEMIS_HEALTHY,
  signature: 'behind',
  groups: [{ ...PAIR_A, tone: 'warn', words: 'replication is behind' }, PAIR_B],
  nodes: [
    ARTEMIS_HEALTHY.nodes[0],
    { ...ARTEMIS_HEALTHY.nodes[1], mark: 'behind', tone: 'warn', state: 'Standby, replication behind' },
    ARTEMIS_HEALTHY.nodes[2],
    artemisNode('b2', 'bravo:61616', {
      role: 'Backup',
      mark: 'unmanaged',
      tone: 'unknown',
      state: 'Found, not managed',
      reason: 'No management URL is set',
      groupIds: ['pair:NID-B'],
      measures: [],
      actions: [{ key: 'addManagementUrl', label: 'Add a management URL' }],
    }),
  ],
  edges: [
    edge({
      from: 'artemis:broker:a1',
      to: 'artemis:broker:a2',
      kind: 'replication',
      words: 'not caught up',
      tone: 'warn',
      broken: true,
      directed: true,
    }),
    ARTEMIS_HEALTHY.edges[1],
  ],
  strip: {
    tone: 'warn',
    answered: 3,
    total: 4,
    items: [
      { key: 'pairs', label: 'Pairs serving', value: 2, unit: 'count', atLeast: false, tone: 'ok', reason: null },
    ],
  },
  attention: [
    {
      id: 'behind-a',
      subject: 'Node NID-A',
      words: 'alpha-backup is not caught up with alpha',
      tone: 'warn',
      path: 'configuration',
    },
  ],
});

/** Two nodes live in one pair. */
export const ARTEMIS_SPLIT = graph({
  ...ARTEMIS_HEALTHY,
  signature: 'split',
  groups: [{ ...PAIR_A, tone: 'danger', words: 'two nodes live in one pair' }],
  nodes: [
    artemisNode('a1', 'alpha', { role: 'Primary', mark: 'split', tone: 'danger', state: 'Live, split brain' }),
    artemisNode('a2', 'alpha-backup', { role: 'Backup', mark: 'split', tone: 'danger', state: 'Live, split brain' }),
  ],
  edges: [],
  strip: { tone: 'danger', answered: 2, total: 2, items: [] },
  attention: [
    {
      id: 'split-a',
      subject: 'Node NID-A',
      words: 'Split brain: alpha and alpha-backup are both live',
      tone: 'danger',
      path: null,
    },
  ],
});

const KAFKA_COLUMNS: TopologyGraph['columns'] = [
  { key: 'version', label: 'Version', kind: 'status', priority: 'low' },
  { key: 'rack', label: 'Rack', kind: 'text', priority: 'high' },
  { key: 'listeners', label: 'Listeners', kind: 'code', priority: 'low' },
];

function kafkaBroker(id: number, rack: string, over: Partial<GraphNode> = {}): GraphNode {
  return node({
    id: `kafka:broker:${id}`,
    name: `broker-${id}`,
    groupIds: [`rack:${rack}`],
    state: 'Serving',
    measures: [
      measure({ key: 'leaders', label: 'Leaders', value: 120 + id, unit: 'count' }),
      measure({ key: 'outOfSync', label: 'Out of sync', value: 0, unit: 'count' }),
      measure({ key: 'replicas', label: 'Copies held', value: 360, unit: 'count' }),
    ],
    facts: [
      fact('version', 'Version', '4.0.0', { kind: 'status' }),
      fact('rack', 'Rack', rack),
      fact('listeners', 'Listeners', `broker-${id}:9092`, { kind: 'code' }),
    ],
    links: [{ label: 'Configuration', path: `kafka/brokers/${id}/config` }],
    ...over,
  });
}

const RACK_A = group({ id: 'rack:a', kind: 'rack', label: 'Rack a' });
const RACK_B = group({ id: 'rack:b', kind: 'rack', label: 'Rack b' });
const QUORUM = group({
  id: 'quorum:controllers',
  kind: 'quorum',
  label: 'Controller quorum',
  words: 'Leader controller-9 with majority',
  quorum: { leader: 'controller-9', majority: true, reason: null },
});
const CONTROLLER = (id: number, lag: number) =>
  node({
    id: `kafka:controller:${id}`,
    name: `controller-${id}`,
    kind: 'controller',
    role: 'Controller',
    groupIds: ['quorum:controllers'],
    measures: [measure({ key: 'voterLag', label: 'Voter lag', value: lag, unit: 'records' })],
    facts: [fact('version', 'Version', '4.0.0', { kind: 'status' })],
  });

/** Three brokers in two racks, dedicated controllers with a leader, copies shared between brokers. */
export const KAFKA_RACKS = graph({
  system: 'kafka',
  columns: KAFKA_COLUMNS,
  groups: [RACK_A, RACK_B, QUORUM],
  nodes: [
    kafkaBroker(1, 'a'),
    kafkaBroker(2, 'a'),
    kafkaBroker(3, 'b'),
    CONTROLLER(9, 0),
    CONTROLLER(10, 12),
    CONTROLLER(11, 0),
  ],
  edges: [
    edge({ from: 'kafka:broker:1', to: 'kafka:broker:2', kind: 'co-replication', words: 'in sync', count: 40 }),
    edge({ from: 'kafka:broker:1', to: 'kafka:broker:3', kind: 'co-replication', words: 'in sync', count: 80 }),
    edge({ from: 'kafka:broker:2', to: 'kafka:broker:3', kind: 'co-replication', words: 'in sync', count: 40 }),
  ],
  strip: {
    tone: 'ok',
    answered: 6,
    total: 6,
    items: [
      {
        key: 'underReplicated',
        label: 'Under-replicated partitions',
        value: 0,
        unit: 'count',
        atLeast: false,
        tone: 'ok',
        reason: null,
      },
      {
        key: 'offline',
        label: 'Offline partitions',
        value: 0,
        unit: 'count',
        atLeast: false,
        tone: 'ok',
        reason: null,
      },
      { key: 'topics', label: 'Topics', value: 2000, unit: 'count', atLeast: true, tone: 'ok', reason: null },
    ],
  },
});

const BROKERS = group({ id: 'cluster:brokers', kind: 'cluster', label: 'Brokers' });

/** A broker that is also a controller: framed with the brokers, and a voter of the quorum. */
function combined(id: number, lag: number, leader = false): GraphNode {
  return kafkaBroker(id, 'a', {
    role: leader ? 'Broker and controller (leader)' : 'Broker and controller',
    groupIds: ['cluster:brokers', 'quorum:controllers'],
    measures: [
      measure({ key: 'leaders', label: 'Leaders', value: 55, unit: 'count' }),
      measure({ key: 'replicas', label: 'Copies held', value: 167, unit: 'count' }),
      measure({ key: 'outOfSync', label: 'Out of sync', value: 0, unit: 'count' }),
      measure({ key: 'voterLag', label: 'Quorum lag', value: lag, unit: 'records' }),
    ],
  });
}

/** Brokers that are also the controllers: one frame of brokers, and the quorum as a band naming its voters and their lag. */
export const KAFKA_COMBINED = graph({
  system: 'kafka',
  columns: KAFKA_COLUMNS,
  groups: [
    BROKERS,
    {
      ...QUORUM,
      words: 'Leader broker-2 with majority',
      quorum: { leader: 'broker-2', majority: true, reason: null },
    },
  ],
  nodes: [combined(1, 0), combined(2, 0, true), combined(3, 14)],
  edges: [
    edge({ from: 'kafka:broker:1', to: 'kafka:broker:2', kind: 'co-replication', words: 'in sync', count: 40 }),
    edge({ from: 'kafka:broker:2', to: 'kafka:broker:3', kind: 'co-replication', words: 'in sync', count: 40 }),
  ],
  strip: { tone: 'ok', answered: 3, total: 3, items: [] },
});

/** One copy out of sync (warn) and a partition with no leader (danger); one broker did not answer. */
export const KAFKA_TROUBLE = graph({
  ...KAFKA_RACKS,
  signature: 'kafka-trouble',
  complete: false,
  incompleteReason: 'broker-3 did not answer, so its copies could not be read',
  nodes: [
    kafkaBroker(1, 'a', { tone: 'warn', state: 'Serving, 3 copies out of sync' }),
    kafkaBroker(2, 'a'),
    kafkaBroker(3, 'b', {
      tone: 'unknown',
      mark: 'down',
      state: 'Not reached',
      reason: 'Connection refused on broker-3:9092',
      measures: [measure({ key: 'leaders', label: 'Leaders', reason: 'The broker did not answer' })],
    }),
    ...KAFKA_RACKS.nodes.slice(3),
  ],
  edges: [
    edge({
      from: 'kafka:broker:1',
      to: 'kafka:broker:2',
      kind: 'co-replication',
      words: 'out of sync',
      tone: 'warn',
      count: 3,
    }),
    edge({
      from: 'kafka:broker:1',
      to: 'kafka:broker:3',
      kind: 'co-replication',
      words: 'offline',
      tone: 'danger',
      broken: true,
      count: 2,
    }),
    edge({ from: 'kafka:broker:2', to: 'kafka:broker:3', kind: 'co-replication', words: 'in sync', count: 40 }),
  ],
  strip: {
    tone: 'danger',
    answered: 5,
    total: 6,
    items: [
      {
        key: 'underReplicated',
        label: 'Under-replicated partitions',
        value: 3,
        unit: 'count',
        atLeast: true,
        tone: 'warn',
        reason: null,
      },
      {
        key: 'offline',
        label: 'Offline partitions',
        value: 2,
        unit: 'count',
        atLeast: true,
        tone: 'danger',
        reason: null,
      },
    ],
  },
  attention: [
    {
      id: 'orders-0',
      subject: 'orders-0',
      words: 'Offline: no leader',
      tone: 'danger',
      path: 'kafka/partitions?topic=orders',
    },
    {
      id: 'orders-3',
      subject: 'orders-3',
      words: 'Out of sync on broker-2',
      tone: 'warn',
      path: 'kafka/partitions?topic=orders',
    },
  ],
});

/** ZooKeeper mode: no controller quorum to read, said in a note; a pre-4.0 note; topic names held back. */
export const KAFKA_NOTES = graph({
  ...KAFKA_RACKS,
  signature: 'kafka-notes',
  groups: [RACK_A, RACK_B],
  nodes: KAFKA_RACKS.nodes.slice(0, 3),
  notes: [
    'The cluster runs in ZooKeeper mode, so there is no controller quorum to read.',
    'Kafka before 4.0 does not report fenced brokers, so a fenced broker reads as serving.',
  ],
  withheld: [
    {
      what: 'topicNames',
      permission: 'destination:read',
      words: 'Topic names are held back: you may not read destinations.',
    },
  ],
  strip: {
    tone: 'unknown',
    answered: 3,
    total: 3,
    items: [
      {
        key: 'quorum',
        label: 'Controller quorum',
        value: null,
        unit: null,
        atLeast: false,
        tone: 'unknown',
        reason: 'ZooKeeper mode',
      },
    ],
  },
  attention: [
    {
      id: 'withheld',
      subject: 'Partitions',
      words: '2 partitions are out of sync; their topic names are withheld',
      tone: 'warn',
      path: null,
    },
  ],
});

/** More broker pairs than the cap: 200 drawn, the rest counted. */
export const KAFKA_CAPPED = graph({
  ...KAFKA_RACKS,
  signature: 'kafka-capped',
  complete: false,
  incompleteReason: 'Edges beyond 200 broker pairs are not drawn',
  omittedEdges: 34,
  notes: ['Capped: 200 of 234 broker pairs are drawn. The table lists every broker.'],
});

const RABBIT_COLUMNS: TopologyGraph['columns'] = [
  { key: 'version', label: 'Version', kind: 'status', priority: 'low' },
  { key: 'listeners', label: 'Listeners', kind: 'code', priority: 'normal' },
];
const RABBIT_GROUP = group({ id: 'cluster:rabbit', kind: 'cluster', label: 'Cluster rabbit' });

function rabbitNode(name: string, over: Partial<GraphNode> = {}): GraphNode {
  return node({
    id: `rabbitmq:broker:rabbit@${name}`,
    name: `rabbit@${name}`,
    role: 'Cluster node',
    groupIds: ['cluster:rabbit'],
    measures: [
      measure({ key: 'memory', label: 'Memory', value: 0.8 * GIB, limit: 3.2 * GIB, unit: 'bytes' }),
      measure({
        key: 'disk',
        label: 'Disk free',
        value: 41 * GIB,
        limit: 48 * 1024 ** 2,
        limitKind: 'floor',
        unit: 'bytes',
      }),
      measure({ key: 'fds', label: 'File descriptors', value: 120, limit: 1024, unit: 'count' }),
      measure({ key: 'uptime', label: 'Uptime', value: 864_000, unit: 'seconds' }),
    ],
    facts: [
      fact('version', 'Version', '4.0.2', { kind: 'status' }),
      fact('listeners', 'Listeners', `amqp ${name}:5672`, { kind: 'code' }),
    ],
    ...over,
  });
}

/** Three nodes, one past its memory limit. */
export const RABBIT_ALARM = graph({
  system: 'rabbitmq',
  columns: RABBIT_COLUMNS,
  groups: [RABBIT_GROUP],
  nodes: [
    rabbitNode('r1'),
    rabbitNode('r2', {
      tone: 'danger',
      state: 'Alarm: memory',
      reason: 'Publishers are blocked until memory falls below the limit',
      measures: [
        measure({ key: 'memory', label: 'Memory', value: 3.5 * GIB, limit: 3.2 * GIB, unit: 'bytes' }),
        measure({
          key: 'disk',
          label: 'Disk free',
          value: 41 * GIB,
          limit: 48 * 1024 ** 2,
          limitKind: 'floor',
          unit: 'bytes',
        }),
        measure({ key: 'fds', label: 'File descriptors', value: 120, limit: 1024, unit: 'count' }),
      ],
    }),
    rabbitNode('r3'),
  ],
  edges: [],
  strip: {
    tone: 'danger',
    answered: 3,
    total: 3,
    items: [
      { key: 'alarms', label: 'Nodes in alarm', value: 1, unit: 'count', atLeast: false, tone: 'danger', reason: null },
    ],
  },
  attention: [
    { id: 'alarm-r2', subject: 'rabbit@r2', words: 'Memory alarm: publishers are blocked', tone: 'danger', path: null },
  ],
});

/** A network split, a federation upstream and a shovel as outside nodes, and the link cap reached. */
export const RABBIT_SPLIT = graph({
  ...RABBIT_ALARM,
  signature: 'rabbit-split',
  complete: false,
  incompleteReason: 'Only the first 500 links were read',
  groups: [RABBIT_GROUP, group({ id: 'external:remote', kind: 'external', label: 'Outside the cluster' })],
  nodes: [
    rabbitNode('r1', { tone: 'danger', state: 'Partitioned from rabbit@r3' }),
    rabbitNode('r2'),
    rabbitNode('r3', { tone: 'danger', state: 'Partitioned from rabbit@r1' }),
    node({
      id: 'ext:eu.example.com:5672',
      name: 'eu.example.com:5672',
      kind: 'external',
      role: 'Upstream',
      groupIds: ['external:remote'],
      tone: 'unknown',
      state: 'Federation link running',
      facts: [fact('listeners', 'Address', 'amqps://eu.example.com:5672/orders', { kind: 'code' })],
      links: [{ label: 'Federation links', path: 'rabbitmq/links' }],
    }),
    node({
      id: 'ext:dr.example.com:5671',
      name: 'dr.example.com:5671',
      kind: 'external',
      role: 'Shovel destination',
      groupIds: ['external:remote'],
      tone: 'ok',
      state: 'Shovel running',
      facts: [],
      links: [{ label: 'Shovels', path: 'rabbitmq/links' }],
    }),
  ],
  edges: [
    edge({
      from: 'rabbitmq:broker:rabbit@r1',
      to: 'rabbitmq:broker:rabbit@r3',
      kind: 'partition',
      words: 'partitioned from each other',
      tone: 'danger',
      broken: true,
    }),
    edge({
      from: 'ext:eu.example.com:5672',
      to: 'rabbitmq:broker:rabbit@r2',
      kind: 'federation',
      words: 'federation running',
      directed: true,
      count: 2,
    }),
    edge({
      from: 'rabbitmq:broker:rabbit@r2',
      to: 'ext:dr.example.com:5671',
      kind: 'shovel',
      words: 'shovel running',
      directed: true,
    }),
  ],
  strip: {
    tone: 'danger',
    answered: 3,
    total: 3,
    items: [
      {
        key: 'partitions',
        label: 'Network splits',
        value: 1,
        unit: 'count',
        atLeast: false,
        tone: 'danger',
        reason: null,
      },
    ],
  },
  attention: [{ id: 'split', subject: 'rabbit@r1', words: 'Partitioned from rabbit@r3', tone: 'danger', path: null }],
});

/** No node answered, and none is known. */
export const NOTHING_ANSWERED = graph({
  system: 'kafka',
  complete: false,
  incompleteReason: 'Connection refused on every bootstrap address',
  strip: { tone: 'unknown', answered: 0, total: 0, items: [] },
});

/* ---------------------------------------------------------------- large clusters */

const RACK_LETTERS = ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'];

/**
 * A Kafka cluster of `racks` racks of `perRack` brokers, for the density tiers and the budgets: a broker's name is its rack
 * letter and its place (`kafka-c07`), its id the Nth broker. Brokers named in `down` do not answer and those in `behind` have
 * copies out of sync; the rack that holds one says so in its words and takes its tone.
 */
export function kafkaCluster(
  racks: number,
  perRack: number,
  trouble: { down?: number[]; behind?: number[] } = {},
): TopologyGraph {
  const down = new Set(trouble.down ?? []);
  const behind = new Set(trouble.behind ?? []);
  const groups: GraphGroup[] = [];
  const nodes: GraphNode[] = [];
  let id = 1;
  for (let r = 0; r < racks; r += 1) {
    const rack = 'az-' + RACK_LETTERS[r];
    const members: number[] = [];
    for (let i = 1; i <= perRack; i += 1, id += 1) {
      members.push(id);
      const name = 'kafka-' + RACK_LETTERS[r] + String(i).padStart(2, '0');
      if (down.has(id)) {
        nodes.push(
          node({
            id: 'kafka:broker:' + id,
            name,
            groupIds: ['rack:' + rack],
            tone: 'danger',
            state: 'Not reached',
            reason: 'Connection refused on ' + name + ':9092',
            measures: [
              measure({ key: 'disk', label: 'Disk used', unit: 'ratio', reason: 'The broker did not answer' }),
              measure({ key: 'leaders', label: 'Leaders', reason: 'The broker did not answer' }),
            ],
          }),
        );
      } else {
        const lag = behind.has(id);
        nodes.push(
          node({
            id: 'kafka:broker:' + id,
            name,
            groupIds: ['rack:' + rack],
            tone: lag ? 'warn' : 'ok',
            state: lag ? 'Serving, 2 copies out of sync' : 'Serving',
            measures: [
              measure({ key: 'disk', label: 'Disk used', value: 0.2 + ((id * 7) % 50) / 100, unit: 'ratio' }),
              measure({ key: 'leaders', label: 'Leaders', value: 100 + ((id * 13) % 60) }),
            ],
          }),
        );
      }
    }
    const downHere = members.filter((m) => down.has(m)).length;
    const behindHere = members.filter((m) => behind.has(m)).length;
    const words = [
      downHere > 0 ? downHere + ' broker down' : null,
      behindHere > 0 ? behindHere + ' with copies out of sync' : null,
    ]
      .filter(Boolean)
      .join(', ');
    groups.push(
      group({
        id: 'rack:' + rack,
        kind: 'rack',
        label: 'Rack ' + rack,
        tone: downHere > 0 ? 'danger' : behindHere > 0 ? 'warn' : 'ok',
        words: words || null,
      }),
    );
  }
  const total = nodes.length;
  const answered = total - down.size;
  return graph({
    system: 'kafka',
    groups,
    nodes,
    complete: down.size === 0,
    incompleteReason: down.size === 0 ? null : down.size + ' broker did not answer, so its copies could not be read',
    strip: {
      tone: down.size > 0 ? 'danger' : behind.size > 0 ? 'warn' : 'ok',
      answered,
      total,
      items: [],
    },
  });
}

/** A hundred brokers in five racks, two down and two behind: the largest size the diagram is proven at. */
export const KAFKA_100 = kafkaCluster(5, 20, { down: [27, 52], behind: [23, 44] });
