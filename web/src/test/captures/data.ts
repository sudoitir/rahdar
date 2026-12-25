import type { components } from '../../kernel/api/schema.d.ts';
import { nameOf, resourceId } from '../../kernel/api/resourceId.ts';
import { ledger } from '../features.ts';
import { figure } from '../overview.ts';
import {
  ARTEMIS_KINDS,
  destinationId,
  KAFKA_KINDS,
  KAFKA_SYSTEM,
  QUEUE_KIND,
  RABBITMQ_KINDS,
  RABBITMQ_SYSTEM,
  subscriptionId,
} from '../wire.ts';
import { BOARD, BROWSED, CLUSTER_IDS, NOW_ISO } from './screens.ts';

/**
 * One estate, seen at one instant, behind every captured screen.
 *
 * What happened: at 14:00:12 the broker artemis-b2 stopped answering. Most consumers of ledger.postings lost their
 * connection with it and never came back, so the queue is acknowledged at a third of the rate it is filled and its
 * backlog has grown from nothing to 61,000 in seven minutes. Unrelated, the Kafka group analytics lost its members at
 * 13:17:20. Every total, series and rate is worked out from the subscription rows below, so the screens agree.
 */
type S = components['schemas'];
type ClusterName = keyof typeof CLUSTER_IDS;

const SECOND = 1_000;
const MINUTE = 60 * SECOND;
export const NOW = Date.parse(NOW_ISO);
const iso = (ms: number) => new Date(ms).toISOString();
const ago = (minutes: number, seconds = 0) => iso(NOW - minutes * MINUTE - seconds * SECOND);
const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);
const round = (value: number, digits = 1) => Number(value.toFixed(digits));

/** A repeatable number in [0, 1) for a seed: the estate looks uneven and is the same on every run. */
function chance(seed: number): number {
  const x = Math.sin(seed * 127.1 + 311.7) * 43_758.5453;
  return x - Math.floor(x);
}

// ── Subscriptions ──────────────────────────────────────────────────────────

const OUTAGE = Date.parse('2026-12-18T14:00:12Z');
const NODE_DOWN = 'artemis-b2';

interface Row {
  name: string;
  destination?: string;
  depth: number;
  consumers: number;
  /** Messages a second in, and out. */
  add: number;
  ack: number;
  delivering?: number;
  scheduled?: number;
  paused?: boolean;
  multicast?: boolean;
  team?: string;
  /** When in and out stopped matching; before it the depth was level. */
  since?: number;
}

const row = (
  name: string,
  depth: number,
  consumers: number,
  add: number,
  ack: number,
  more: Partial<Row> = {},
): Row => ({ name, depth, consumers, add, ack, ...more });

const PAYMENTS: Row[] = [
  row('ledger.postings', 61_218, 2, 214.6, 71.2, { team: 'Ledger', since: OUTAGE, delivering: 400 }),
  row('settlement.batch', 8_640, 4, 0, 2.6, { team: 'Settle', since: NOW - 6 * 60 * MINUTE, delivering: 200 }),
  row('payouts.scheduled', 4_310, 2, 0, 0, { team: 'Payouts', paused: true, scheduled: 4_310 }),
  row('direct-debit.collections', 1_960, 2, 3.1, 0, { team: 'Payouts', paused: true, since: NOW - 632 * SECOND }),
  row('refunds.requested', 1_204, 3, 8.4, 5.9, { team: 'Cards', since: OUTAGE, delivering: 60 }),
  row('notifications.webhooks', 742, 6, 38.9, 37.2, { since: OUTAGE, delivering: 120 }),
  row('fraud.scores', 412, 8, 96.4, 96.4, { team: 'Risk', delivering: 160 }),
  row('fraud.review.manual', 326, 0, 0.2, 0, { team: 'Risk', since: NOW - 27 * MINUTE }),
  row('receipts.email', 268, 4, 22.4, 22.4, { delivering: 80 }),
  row('card.authorisations', 184, 24, 96.4, 96.4, { team: 'Cards', delivering: 184 }),
  row('DLQ', 137, 0, 0.3, 0, { since: OUTAGE }),
  row('card.captures', 96, 12, 41.2, 41.2, { team: 'Cards', delivering: 72 }),
  row('ledger.reconciliation', 88, 1, 1.4, 1.4, { team: 'Ledger', delivering: 20 }),
  row('sanctions.screening', 76, 4, 12.8, 12.8, { team: 'Risk', delivering: 40 }),
  row('fraud.decisions', 58, 6, 96.4, 96.4, { team: 'Risk', delivering: 58 }),
  row('fx.conversions', 37, 4, 7.3, 7.3, { team: 'Treasury', delivering: 24 }),
  row('audit.trail', 31, 2, 64.1, 64.1, { multicast: true, delivering: 31 }),
  row('payouts.instant', 22, 6, 12.8, 12.8, { team: 'Payouts', delivering: 22 }),
  row('notifications.push', 19, 3, 27.5, 27.5, { delivering: 19 }),
  row('wallet.balances', 17, 4, 18.2, 18.2, { team: 'Wallet', multicast: true, delivering: 12 }),
  row('bank.statements.inbound', 14, 2, 0.6, 0.6, { team: 'Treasury', delivering: 4 }),
  row('chargebacks.evidence', 12, 1, 0.2, 0.2, { team: 'Cards', delivering: 1 }),
  row('tax.calculations', 9, 2, 5.7, 5.7, { delivering: 6 }),
  row('wallet.topups', 6, 3, 4.4, 4.4, { team: 'Wallet', delivering: 5 }),
  row('chargebacks.opened', 5, 1, 0.3, 0.3, { team: 'Cards', delivering: 1 }),
  row('card.reversals', 3, 4, 1.6, 1.6, { team: 'Cards', delivering: 2 }),
  row('sanctions.hits', 2, 1, 0.1, 0.1, { team: 'Risk' }),
  row('invoices.issued', 0, 2, 2.1, 2.1),
  row('fx.rates', 0, 9, 4, 4, { team: 'Treasury', multicast: true }),
  row('refunds.completed', 0, 3, 5.9, 5.9, { team: 'Cards' }),
  row('settlement.reports', 0, 1, 0.1, 0.1, { team: 'Settle' }),
  row('merchants.onboarding', 0, 2, 0.1, 0.1),
  row('merchants.limits', 0, 2, 0.4, 0.4, { multicast: true }),
  row('ledger.snapshots', 0, 1, 0, 0, { team: 'Ledger' }),
  row('receipts.sms', 0, 2, 3.2, 3.2),
  row('ExpiryQueue', 0, 0, 0, 0),
];

/** Groups on topics: the depth is the lag, the consumers are the members. */
const EVENTS: Row[] = [
  row('analytics', 4_800, 0, 1.6, 0, { destination: 'orders', team: 'Data', since: NOW - 3_000 * SECOND }),
  row('fulfilment', 12, 6, 1.6, 1.6, { destination: 'orders', team: 'Orders' }),
  row('order-emails', 3, 3, 1.6, 1.6, { destination: 'orders' }),
  row('search-index', 214, 4, 46.2, 46.2, { destination: 'products', team: 'Search' }),
  row('recommendations', 1_126, 8, 118.4, 118.4, { destination: 'page-views', team: 'Data' }),
  row('sessions', 640, 8, 118.4, 118.4, { destination: 'page-views', team: 'Data' }),
  row('stock-levels', 41, 6, 22.7, 22.7, { destination: 'inventory' }),
  row('carrier-updates', 8, 3, 9.8, 9.8, { destination: 'shipments', team: 'Orders' }),
];

const CHECKOUT: Row[] = [
  row('basket.expiry', 1_420, 2, 6.2, 6.2, { delivering: 40 }),
  row('checkout.requests', 64, 12, 52.3, 52.3, { delivering: 64 }),
  row('vouchers.redeem', 7, 2, 3.4, 3.4, { delivering: 6 }),
  row('stock.reserve', 38, 8, 31.9, 31.9, { delivering: 32 }),
  row('stock.release', 0, 4, 4.1, 4.1),
  row('address.lookup', 2, 4, 14.7, 14.7, { delivering: 2 }),
];

const BACKOFFICE: Row[] = [
  row('reports.nightly', 310, 1, 0, 0),
  row('exports.finance', 24, 1, 0.4, 0.4, { delivering: 5 }),
  row('documents.scan', 11, 2, 1.1, 1.1, { delivering: 4 }),
  row('ActiveMQ.DLQ', 0, 0, 0, 0),
];

/** The messages waiting on a row at an instant: level until `since`, then moving at the net rate to today's depth. */
function depthAt(r: Row, at: number): number {
  const start = Math.max(r.since ?? NOW, at);
  return Math.max(0, r.depth - ((r.add - r.ack) * (NOW - start)) / SECOND);
}
/** What a row acknowledges at an instant: as much as arrives, until `since`. */
const ackAt = (r: Row, at: number) => (r.since !== undefined && at >= r.since ? r.ack : r.add);

// ── Clusters ───────────────────────────────────────────────────────────────

interface Cluster {
  name: ClusterName;
  id: string;
  system: S['SystemView'];
  ledger: 'artemis' | 'kafka' | 'rabbitmq' | 'activemq';
  kinds: S['KindView'][];
  environmentId: string;
  description: string;
  /** Broker names; the first of an Artemis pair serves. */
  nodes: string[];
  version: string;
  rows: Row[];
}

const ENVIRONMENT = {
  production: '0198c1a0-0000-7000-8000-0000000000e1',
  staging: '0198c1a0-0000-7000-8000-0000000000e2',
};

export const environments: S['EnvironmentView'][] = [
  { id: ENVIRONMENT.production, name: 'production', colour: null, sortOrder: 1 },
  { id: ENVIRONMENT.staging, name: 'staging', colour: null, sortOrder: 2 },
];

const INTERNAL_CA: S['CertificateFacts'] = {
  subject: 'CN=Meridian Internal CA 2,O=Meridian',
  issuer: 'CN=Meridian Root,O=Meridian',
  expiresAt: '2029-04-02T10:00:00Z',
  fingerprint: '5f1c',
};

export const certificates: S['CertificateView'][] = [
  {
    id: '0198c1a0-0000-7000-8000-0000000000c1',
    name: 'internal-ca',
    authorities: [INTERNAL_CA],
    client: null,
    expiresAt: INTERNAL_CA.expiresAt,
    updatedAt: '2026-04-02T10:00:00Z',
    clusters: ['eu-west-artemis', 'ap-south-rabbitmq'],
  },
  {
    id: '0198c1a0-0000-7000-8000-0000000000c2',
    name: 'kafka-client-2026',
    authorities: [INTERNAL_CA],
    client: {
      subject: 'CN=console.meridian.internal,O=Meridian',
      issuer: INTERNAL_CA.subject,
      expiresAt: new Date(NOW + 9 * 86_400_000).toISOString(),
      fingerprint: '9d02',
    },
    expiresAt: new Date(NOW + 9 * 86_400_000).toISOString(),
    updatedAt: '2026-01-04T10:00:00Z',
    clusters: ['us-east-kafka'],
  },
  {
    id: null,
    name: 'legacy-truststore',
    authorities: [],
    client: null,
    expiresAt: null,
    updatedAt: null,
    clusters: [],
  },
];

const CLASSIC_KINDS: S['KindView'][] = [
  {
    id: 'activemq.queue',
    resourceClass: 'SUBSCRIPTION',
    partitioned: false,
    label: { singular: 'Queue', plural: 'Queues' },
    verbs: ['browse', 'create', 'delete', 'send', 'purge', 'pause', 'resume', 'move-messages', 'delete-messages'],
  },
  {
    id: 'activemq.topic',
    resourceClass: 'DESTINATION',
    partitioned: false,
    label: { singular: 'Topic', plural: 'Topics' },
    verbs: ['create', 'delete', 'send'],
  },
];

const CLUSTERS: Cluster[] = [
  {
    name: 'eu-west-artemis',
    id: CLUSTER_IDS['eu-west-artemis'],
    system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' },
    ledger: 'artemis',
    kinds: ARTEMIS_KINDS,
    environmentId: ENVIRONMENT.production,
    description: 'Card, payout and ledger messaging',
    nodes: ['artemis-a1', 'artemis-a2', 'artemis-b1', NODE_DOWN, 'artemis-c1', 'artemis-c2'],
    version: '2.42.0',
    rows: PAYMENTS,
  },
  {
    name: 'us-east-kafka',
    id: CLUSTER_IDS['us-east-kafka'],
    system: KAFKA_SYSTEM,
    ledger: 'kafka',
    kinds: KAFKA_KINDS,
    environmentId: ENVIRONMENT.production,
    description: 'Domain events of the shop',
    nodes: ['kafka-1', 'kafka-2', 'kafka-3'],
    version: '4.1.0',
    rows: EVENTS,
  },
  {
    name: 'ap-south-rabbitmq',
    id: CLUSTER_IDS['ap-south-rabbitmq'],
    system: RABBITMQ_SYSTEM,
    ledger: 'rabbitmq',
    kinds: RABBITMQ_KINDS,
    environmentId: ENVIRONMENT.production,
    description: 'Work queues of the checkout',
    nodes: ['rabbitmq-1', 'rabbitmq-2', 'rabbitmq-3'],
    version: '4.2.1',
    rows: CHECKOUT,
  },
  {
    name: 'eu-north-activemq',
    id: CLUSTER_IDS['eu-north-activemq'],
    system: { id: 'activemq', name: 'Apache ActiveMQ Classic' },
    ledger: 'activemq',
    kinds: CLASSIC_KINDS,
    environmentId: ENVIRONMENT.staging,
    description: 'Reports and document exports',
    nodes: ['activemq-1'],
    version: '6.1.7',
    rows: BACKOFFICE,
  },
];

export const clusterOf = (id: string) => CLUSTERS.find((c) => c.id === id);
const payments = CLUSTERS[0];
const events = CLUSTERS[1];
const refOf = (c: Cluster): S['EstateClusterRef'] => ({ id: c.id, name: c.name, system: c.system.name });

const degraded = (c: Cluster) => c.nodes.includes(NODE_DOWN);
const isDown = (node: string) => node === NODE_DOWN;
/** An Artemis pair's second broker stands by; every broker of the other systems serves. */
const standsBy = (c: Cluster, node: string) => c.ledger === 'artemis' && node.endsWith('2');
const serving = (c: Cluster) => c.nodes.filter((node) => !standsBy(c, node));
const answering = (c: Cluster) => c.nodes.filter((node) => !isDown(node)).length;
/** Kafka and RabbitMQ report what waits and not what moves. */
const reportsRates = (c: Cluster) => c.ledger === 'artemis' || c.ledger === 'activemq';
const nodeId = (c: Cluster, node: string) => `${c.id.slice(0, -4)}${c.id.slice(-1)}0${c.nodes.indexOf(node)}0`;
const CAUSE = `${NODE_DOWN} is unreachable.`;
const NODE_ERROR = 'Connection timed out after 5 s.';

function health(c: Cluster): S['HealthView'] {
  return {
    clusterId: c.id,
    level: degraded(c) ? 'DEGRADED' : 'OK',
    liveEndpointNames: serving(c),
    splitBrain: 'NONE',
    replicationBehind: false,
    notes: degraded(c) ? [CAUSE] : [],
    credentialRejections: [],
  };
}

function endpoint(c: Cluster, node: string): S['NodeEndpointView'] {
  const down = isDown(node);
  const backup = standsBy(c, node);
  return {
    id: nodeId(c, node),
    name: node,
    haRole: c.ledger !== 'artemis' ? 'STANDALONE' : backup ? 'BACKUP' : 'PRIMARY',
    state: down ? 'UNREACHABLE' : 'STARTED',
    // The server keeps the last role of a node that no longer answers.
    active: !backup,
    replicaSync: backup && !down ? true : null,
    version: c.version,
    versionSupport: 'SUPPORTED',
    lastError: down ? NODE_ERROR : null,
    lastErrorKind: down ? 'UNREACHABLE' : null,
    lastSeenAt: down ? iso(OUTAGE) : ago(0, 4),
    urlSource: 'SEED',
    coreUrlManual: false,
    manageable: true,
  };
}

export function topology(c: Cluster): S['TopologyView'] {
  const groups = c.ledger === 'artemis' ? serving(c).map((n) => [n, n.replace(/1$/, '2')]) : c.nodes.map((n) => [n]);
  return {
    clusterId: c.id,
    nodes: groups.map((names) => ({
      artemisNodeId: null,
      splitBrain: 'NONE',
      replicationBehind: false,
      endpoints: names.map((n) => endpoint(c, n)),
    })),
  };
}

const featuresOf = (c: Cluster): S['ClusterFeaturesView'] => ledger({}, { assessedAt: ago(1) }, c.ledger);

export const clusterDetail = (c: Cluster): S['ClusterDetail'] => ({
  id: c.id,
  name: c.name,
  description: c.description,
  topology: topology(c),
  features: featuresOf(c),
  health: health(c),
  environmentId: c.environmentId,
  connection: null,
  system: c.system,
  kinds: c.kinds,
});

export const clusterSummaries: S['ClusterSummary'][] = CLUSTERS.map((c) => ({
  id: c.id,
  name: c.name,
  description: c.description,
  health: degraded(c) ? 'DEGRADED' : 'OK',
  healthCause: degraded(c) ? CAUSE : null,
  reachability: degraded(c) ? 'PARTIAL' : 'REACHABLE',
  lastSeenAt: ago(0, 4),
  nodeCount: c.nodes.length,
  updatedAt: ago(0, 4),
  environmentId: c.environmentId,
  system: c.system,
  kinds: c.kinds,
  features: Object.fromEntries(featuresOf(c).entries.map((e) => [e.id, e.state])),
}));

// ── Subscriptions and consumer health on the wire ──────────────────────────

const QUEUE: S['KindName'] = { singular: 'Queue', plural: 'Queues' };

function identity(c: Cluster, r: Row): Pick<S['SubscriptionView'], 'id' | 'kind' | 'kindLabel' | 'destination'> {
  switch (c.ledger) {
    case 'artemis':
      return { id: subscriptionId(r.name), kind: QUEUE_KIND, kindLabel: QUEUE, destination: destinationId(r.name) };
    case 'kafka': {
      const topic = r.destination ?? '';
      return {
        id: resourceId('kafka.group-topic', r.name, topic),
        kind: 'kafka.group-topic',
        kindLabel: { singular: 'Group on topic', plural: 'Groups on topics' },
        destination: resourceId('kafka.topic', topic),
      };
    }
    case 'rabbitmq':
      return {
        id: resourceId('rabbitmq.quorum-queue', 'shop', r.name),
        kind: 'rabbitmq.quorum-queue',
        kindLabel: { singular: 'Quorum queue', plural: 'Quorum queues' },
        destination: null,
      };
    default:
      return { id: resourceId('activemq.queue', r.name), kind: 'activemq.queue', kindLabel: QUEUE, destination: null };
  }
}

/** A count shared out over nodes, unevenly and without losing one. */
function share(total: number, parts: number, seed: number): number[] {
  const weights = Array.from({ length: parts }, (_, i) => 0.7 + 0.6 * chance(seed + i));
  const all = sum(weights);
  const out = weights.map((w) => Math.floor((total * w) / all));
  out[0] += total - sum(out);
  return out;
}

const teamId = (name: string) => `team-${name.toLowerCase()}`;
const LAG_REASON = 'Estimated from the offsets of the last read.';

export function subscriptions(c: Cluster): S['SubscriptionView'][] {
  // Kafka and RabbitMQ answer for the cluster as a whole, and the server files what they say under one member.
  const clusterWide = c.ledger === 'kafka' || c.ledger === 'rabbitmq';
  const nodes = clusterWide ? c.nodes.slice(0, 1) : serving(c);
  return c.rows.map((r, i): S['SubscriptionView'] => {
    const depth = share(r.depth, nodes.length, i * 7 + 1);
    const consumers = share(r.consumers, nodes.length, i * 7 + 2);
    const delivering = share(r.delivering ?? 0, nodes.length, i * 7 + 3);
    const scheduled = share(r.scheduled ?? 0, nodes.length, i * 7 + 1);
    return {
      ...identity(c, r),
      name: r.name,
      nativeAttributes: c.ledger === 'artemis' ? { routingType: r.multicast ? 'MULTICAST' : 'ANYCAST' } : {},
      durable: true,
      backlog:
        c.ledger === 'kafka'
          ? { value: r.depth, accuracy: 'ESTIMATE', reason: LAG_REASON, breakdown: true }
          : { value: r.depth, accuracy: 'EXACT', reason: null, breakdown: false },
      totalConsumerCount: r.consumers,
      totalDeliveringCount: r.delivering ?? 0,
      totalScheduledCount: r.scheduled ?? 0,
      nodesPresent: clusterWide ? c.nodes.length : nodes.length,
      nodesTotal: clusterWide ? c.nodes.length : nodes.length,
      clusterWide,
      paused: r.paused ?? false,
      perNode: nodes.map((node, n) => ({
        nodeId: nodeId(c, node),
        nodeName: node,
        stale: false,
        lastSeenAt: ago(0, 4),
        messageCount: depth[n],
        consumerCount: consumers[n],
        deliveringCount: delivering[n],
        scheduledCount: scheduled[n],
        paused: r.paused ?? false,
      })),
      allowedActions: [
        'subscription:read',
        'subscription:pause',
        'subscription:purge',
        'subscription:update',
        'subscription:delete',
        'message:read',
        'message:send',
        'message:move',
        'message:delete',
      ],
      ownerTeam: r.team ? { id: teamId(r.team), name: r.team } : null,
      deadLetter: r.name.endsWith('DLQ'),
    };
  });
}

const NO_CONSUMERS =
  'No consumers are attached, so nothing is draining this subscription. Start or fix the consuming application.';

const declaresDeadLetters = (c: Cluster) => c.ledger === 'artemis' || c.ledger === 'activemq';

/** The verdict the server's own rules give a row, in its words. */
function verdictOf(
  c: Cluster,
  r: Row,
): Pick<S['ConsumerHealthView'], 'verdict' | 'severity' | 'cause' | 'holds' | 'newDeadLetters'> {
  const net = r.add - r.ack;
  if (r.paused) {
    const cause = 'Paused, so nothing is being dispatched. The backlog is expected until it is resumed.';
    return { verdict: 'PAUSED', severity: 1, cause };
  }
  if (r.consumers === 0 && r.depth > 0 && declaresDeadLetters(c) && r.name.endsWith('DLQ')) {
    const cause = `${r.depth} dead letters arrived in the last 24 h, the newest 1 min ago.`;
    return { verdict: 'DEAD_LETTERS_ARRIVING', severity: 4, cause, holds: 'DEAD_LETTERS', newDeadLetters: r.depth };
  }
  if (r.consumers === 0 && r.depth > 0) return { verdict: 'NO_CONSUMERS', severity: 4, cause: NO_CONSUMERS };
  if (net > 0) {
    const rates = `Arriving at ${r.add.toFixed(2)} msg/s and acknowledged at ${r.ack.toFixed(2)} msg/s`;
    const cause = `${rates}, so the backlog grows by ${net.toFixed(2)} msg/s. Add consumer capacity, or slow the producers.`;
    return { verdict: 'FALLING_BEHIND', severity: 2, cause };
  }
  if (net < 0) {
    const minutes = Math.round(r.depth / -net / 60);
    const cause = `Draining at ${(-net).toFixed(2)} msg/s net. At this rate the backlog clears in about ${minutes}m.`;
    return { verdict: 'DRAINING', severity: 1, cause };
  }
  return { verdict: 'HEALTHY', severity: 0, cause: 'Keeping up with what arrives.' };
}

export function consumerHealth(c: Cluster): S['ConsumerHealthView'][] {
  return subscriptions(c)
    .map((s, i): S['ConsumerHealthView'] => {
      const r = c.rows[i];
      const net = round(r.add - r.ack, 2);
      return {
        destination: s.destination,
        subscription: s.id,
        name: s.name,
        kind: s.kind,
        kindLabel: s.kindLabel,
        ...verdictOf(c, r),
        source: 'DERIVED',
        brokerConsumerName: null,
        depth: r.depth,
        consumers: r.consumers,
        delivering: s.totalDeliveringCount,
        scheduled: s.totalScheduledCount,
        paused: s.paused,
        depthSlopePerSecond: net,
        addRate: reportsRates(c) ? r.add : null,
        ackRate: reportsRates(c) ? r.ack : null,
        netRate: reportsRates(c) ? net : null,
        ackRatePerConsumer: reportsRates(c) && r.consumers > 0 ? round(r.ack / r.consumers, 2) : null,
        drainEtaSeconds: net < 0 ? Math.round(r.depth / -net) : null,
        asOf: ago(0, 9),
        sampleSpanSeconds: 60,
        stale: false,
        nodesPresent: s.nodesPresent,
        nodesTotal: s.nodesTotal,
        // What waits arrived over the last depth / arrivals seconds.
        oldestWaitingSince:
          reportsRates(c) && r.depth > 0 && r.add > 0 ? ago(Math.min(1440, r.depth / r.add / 60)) : null,
        oldestWaitingAtLeast: r.add > 0 && r.depth / r.add > 86_400,
      };
    })
    .sort((a, b) => b.severity - a.severity || (b.depth ?? 0) - (a.depth ?? 0));
}

const ARRIVING = 'DEAD_LETTERS_ARRIVING';
const arrivingRows = (c: Cluster) => consumerHealth(c).filter((h) => h.verdict === ARRIVING);
const arrivingWords = (h: S['ConsumerHealthView']) => `${h.newDeadLetters} new dead letters, ${h.depth} waiting`;

/** The subscriptions the server calls stalled: none of them is being consumed while messages wait. */
const stalledRows = (c: Cluster) => consumerHealth(c).filter((h) => h.verdict === 'NO_CONSUMERS');

const standing = (c: Cluster, id: string): S['SubscriptionStanding'] | null => {
  const h = consumerHealth(c).find((x) => x.subscription === id);
  return h
    ? {
        verdict: h.verdict,
        cause: h.cause,
        paused: h.paused,
        arriving: h.addRate,
        leaving: h.ackRate,
        net: h.netRate ?? h.depthSlopePerSecond,
        drainEtaSeconds: h.drainEtaSeconds,
        holds: h.holds,
        newDeadLetters: h.newDeadLetters,
      }
    : null;
};

/** A subscription as the estate's own lists give it. */
export const estateRow = (c: Cluster, s: S['SubscriptionView']): S['TopBacklog'] => ({
  cluster: refOf(c),
  subscriptionId: s.id,
  name: s.name,
  kind: s.kind,
  destination: s.destination ? nameOf(s.destination) : null,
  backlog: { value: s.backlog.value, accuracy: s.backlog.accuracy, reason: s.backlog.reason },
  consumers: s.totalConsumerCount,
  standing: standing(c, s.id),
});

/** The broker that stopped answering, as the server names it. */
const silentNodes = (c: Cluster): S['SilentNode'][] =>
  c.nodes.filter(isDown).map((node) => ({
    id: nodeId(c, node),
    name: node,
    state: 'NO_ANSWER',
    since: iso(OUTAGE),
    sinceKind: 'EXACT',
    reason: null,
    peers: [{ name: node.replace(/2$/, '1'), serving: true }],
    role: 'BACKUP',
  }));

// ── History ────────────────────────────────────────────────────────────────

const WINDOW = 60;
/** The end of the newest complete minute. */
const SERIES_TO = Math.floor(NOW / MINUTE) * MINUTE;
/** The two minutes in which the console restarted and took no sample. */
const MISSED = [SERIES_TO - 29 * MINUTE, SERIES_TO - 28 * MINUTE];

/** Traffic is never level: a slow swell, a quicker one, and the unevenness of single minutes. */
function noise(at: number, seed: number): number {
  const m = at / MINUTE;
  return (
    1 +
    0.05 * Math.sin(m / 11 + seed) +
    0.025 * Math.sin(m / 3.7 + seed * 2) +
    0.05 * (chance((m % 9_973) + seed) - 0.5)
  );
}

type Metric = S['EstateMetricSeries']['metric'];

function valueAt(c: Cluster, metric: Metric, at: number): number {
  const seed = CLUSTERS.indexOf(c) * 13 + 5;
  if (metric === 'openbroker.enqueued') return sum(c.rows.map((r) => r.add)) * noise(at, seed);
  if (metric === 'openbroker.acknowledged') return sum(c.rows.map((r) => ackAt(r, at))) * noise(at - MINUTE, seed);
  // Only what is level wavers; a depth that grows or drains is read at the end of its minute.
  return sum(c.rows.map((r) => depthAt(r, at + MINUTE) * (r.since === undefined ? noise(at, seed) : 1)));
}

const minutes = (count: number, end: number) =>
  Array.from({ length: count }, (_, i) => end - (count - i) * MINUTE).filter((at) => !MISSED.includes(at));

/** The clusters that report a metric: every one its backlog, some their rates. */
const reporting = (metric: Metric) => CLUSTERS.filter((c) => metric === 'openbroker.backlog' || reportsRates(c));

const pointsOf = (clusters: Cluster[], metric: Metric, times: number[]): S['SeriesPoint'][] =>
  times.map((at) => ({
    ts: iso(at),
    value: round(sum(clusters.map((c) => valueAt(c, metric, at))), metric === 'openbroker.backlog' ? 0 : 1),
  }));

function metricSeries(metric: Metric): S['EstateMetricSeries'] {
  const now = minutes(WINDOW, SERIES_TO);
  const before = minutes(WINDOW, SERIES_TO - WINDOW * MINUTE);
  const gauge = metric === 'openbroker.backlog';
  return {
    metric,
    kind: gauge ? 'GAUGE' : 'RATE',
    unit: gauge ? 'messages' : 'messages/s',
    accuracy: gauge ? 'ESTIMATE' : 'EXACT',
    reason: gauge ? 'includes backlogs the system estimates (Apache Kafka)' : null,
    total: pointsOf(reporting(metric), metric, now),
    previous: pointsOf(reporting(metric), metric, before),
    coverage: now.length / WINDOW,
    previousCoverage: before.length / WINDOW,
    top: reporting(metric)
      .map((c) => {
        const points = pointsOf([c], metric, now);
        return { cluster: refOf(c), mean: round(sum(points.map((p) => p.value)) / points.length), points };
      })
      .sort((a, b) => b.mean - a.mean),
    others: null,
    leftOut: CLUSTERS.filter((c) => !reporting(metric).includes(c)).map((c) => ({
      cluster: refOf(c),
      cause: 'NOT_REPORTED',
      reason: `${c.system.name} does not report it.`,
    })),
    leftOutTruncated: 0,
  };
}

export const estateSeries: S['EstateSeries'] = {
  range: '1h',
  from: iso(SERIES_TO - WINDOW * MINUTE),
  to: iso(SERIES_TO),
  stepSeconds: 60,
  adjusted: false,
  adjustedReason: null,
  clusters: CLUSTERS.length,
  metrics: (['openbroker.enqueued', 'openbroker.acknowledged', 'openbroker.backlog'] as const).map(metricSeries),
};

/** What waited in one subscription over the last hour, from the row every other screen is worked out from. */
export function subscriptionHour(c: Cluster, id: string): S['MetricSeriesResponse'] | undefined {
  const r = c.rows[subscriptions(c).findIndex((s) => s.id === id)];
  if (!r) return undefined;
  const points = minutes(WINDOW, SERIES_TO).map((at) => ({ ts: iso(at), value: Math.round(depthAt(r, at + MINUTE)) }));
  return {
    from: iso(SERIES_TO - WINDOW * MINUTE),
    to: iso(SERIES_TO),
    step: 'PT1M',
    truncated: false,
    series: [{ metric: 'openbroker.backlog', kind: 'GAUGE', unit: 'messages', points }],
  };
}

/** What moves through a cluster now: the newest complete minute. */
export function flowOf(c: Cluster, metric: 'openbroker.enqueued' | 'openbroker.acknowledged'): S['FlowRate'] {
  if (!reportsRates(c))
    return { perSecond: null, state: 'NOT_REPORTED', reason: `${c.system.name} does not report it.`, atLeast: false };
  return {
    perSecond: pointsOf([c], metric, [SERIES_TO - MINUTE])[0].value,
    state: 'OK',
    reason: null,
    atLeast: c.nodes.some(isDown),
  };
}

/** A cluster's own last hour of the metrics asked for. */
export function clusterHour(c: Cluster, metrics: string[]): S['MetricSeriesResponse'] {
  return {
    from: iso(SERIES_TO - WINDOW * MINUTE),
    to: iso(SERIES_TO),
    step: 'PT1M',
    truncated: false,
    series: metrics.map((metric) => ({
      metric,
      kind: metric === 'openbroker.backlog' ? 'GAUGE' : 'RATE',
      unit: metric === 'openbroker.backlog' ? 'messages' : 'messages/s',
      points: pointsOf([c], metric as Metric, minutes(WINDOW, SERIES_TO)),
    })),
  };
}

/** A cluster's messages added over the last hour, in two-minute buckets. */
function rateOf(c: Cluster): S['Rate'] {
  const times = minutes(WINDOW, SERIES_TO).filter((at) => (SERIES_TO - MINUTE - at) % (2 * MINUTE) === 0);
  return {
    state: reportsRates(c) ? 'OK' : 'NOT_REPORTED',
    reason: reportsRates(c) ? null : `${c.system.name} does not report messages added.`,
    windowSeconds: 3_600,
    stepSeconds: 120,
    points: reportsRates(c) ? pointsOf([c], 'openbroker.enqueued', times) : [],
  };
}

// ── A board, and the outlook ───────────────────────────────────────────────

const panel = (id: string, kind: S['Panel']['kind'], more: Partial<S['Panel']> = {}): S['Panel'] => ({
  id,
  kind,
  width: 2,
  metric: 'openbroker.backlog',
  clusters: [payments.id],
  splitBy: 'TOTAL',
  ...more,
});

export const board: S['BoardView'] = {
  id: BOARD,
  name: 'Payments on call',
  range: '1h',
  panels: [
    panel('waiting', 'FIGURE', { width: 1, compare: true, warnAt: 50_000 }),
    panel('in', 'FIGURE', { width: 1, compare: true, metric: 'openbroker.enqueued' }),
    panel('out', 'FIGURE', { width: 1, compare: true, metric: 'openbroker.acknowledged' }),
    panel('ledger', 'FIGURE', {
      width: 1,
      title: 'Consumers of ledger.postings',
      metric: 'openbroker.consumer.count',
      name: '"ledger.postings"',
      criticalAt: 1,
    }),
    panel('waiting-by', 'CHART', { splitBy: 'SUBSCRIPTION', top: 5 }),
    panel('in-by', 'CHART', { metric: 'openbroker.enqueued', splitBy: 'SUBSCRIPTION', top: 5 }),
    panel('largest', 'TOP', { splitBy: 'SUBSCRIPTION', top: 8 }),
    panel('alerts', 'ALERTS', { metric: null }),
  ],
  audience: 'EVERYONE',
  team: null,
  owner: 'nadia.rahimi',
  mine: true,
  updatedAt: ago(3 * 24 * 60),
};

/** What one subscription reads at an instant. */
function rowAt(r: Row, metric: string, at: number): number {
  if (metric === 'openbroker.enqueued') return r.add * noise(at, r.name.length);
  if (metric === 'openbroker.acknowledged') return ackAt(r, at) * noise(at, r.name.length);
  if (metric === 'openbroker.consumer.count') return r.consumers;
  return depthAt(r, at + MINUTE) * (r.since === undefined ? noise(at, r.name.length) : 1);
}

/** The answer to a board's panel: a metric by the minute, in all, for each cluster or for the largest subscriptions. */
export function queried(asked: URLSearchParams): S['SeriesQueryResponse'] {
  const metric = asked.get('metric') ?? '';
  const splitBy = (asked.get('splitBy') ?? 'TOTAL') as S['SeriesQueryResponse']['splitBy'];
  const [from, to] = [asked.get('from') ?? '', asked.get('to') ?? ''].map((time) => Date.parse(time));
  const rate = metric === 'openbroker.enqueued' || metric === 'openbroker.acknowledged';
  const ids = asked.getAll('cluster');
  const wanted = CLUSTERS.filter((c) => ids.length === 0 || ids.includes(c.id));
  const read = wanted.filter((c) => !rate || reportsRates(c));
  const only = asked.get('name')?.replaceAll('"', '');
  const clusterRef = (c: Cluster) => ({ id: c.id, name: c.name, system: c.system.name });
  const count = Math.round((to - from) / MINUTE);
  const points = (rows: Row[], end: number, shift = 0) =>
    minutes(count, end).map((at) => ({
      ts: iso(at + shift),
      value: round(sum(rows.map((r) => rowAt(r, metric, at))), rate ? 1 : 0),
    }));
  const rowsOf = (c: Cluster) => c.rows.filter((r) => !only || r.name === only);
  const line = (rows: Row[], of: Partial<S['QueriedSeries']>): S['QueriedSeries'] => ({
    partial: false,
    points: points(rows, to),
    before: asked.get('compare') === 'true' ? points(rows, from, to - from) : null,
    ...of,
  });
  const lines = {
    TOTAL: () => [line(read.flatMap(rowsOf), {})],
    CLUSTER: () => read.map((c) => line(rowsOf(c), { cluster: clusterRef(c) })),
    SUBSCRIPTION: () =>
      read.flatMap((c) =>
        rowsOf(c).map((r) =>
          line([r], {
            cluster: clusterRef(c),
            subscription: { name: r.name, within: r.destination ?? null, id: identity(c, r).id },
          }),
        ),
      ),
  }[splitBy]();
  const total = (s: S['QueriedSeries']) => sum(s.points.map((p) => p.value));
  const top = Number(asked.get('top') ?? 5);
  return {
    metric,
    kind: rate ? 'RATE' : 'GAUGE',
    unit: rate ? 'messages/s' : 'messages',
    splitBy,
    from: iso(from),
    to: iso(to),
    step: 'PT1M',
    truncated: false,
    series: lines.sort((a, b) => total(b) - total(a)).slice(0, top),
    more: Math.max(0, lines.length - top),
    notReported: wanted.filter((c) => !read.includes(c)).map(clusterRef),
    unknownClusters: 0,
  };
}

const groupOf = (name: string) => {
  const r = events.rows.find((e) => e.name === name)!;
  return { cluster: refOf(events), subject: r.name, subjectId: identity(events, r).id, destination: r.destination };
};
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

export const outlook: S['OutlookView'] = {
  at: iso(NOW),
  items: [
    { kind: 'LOST', ...groupOf('recommendations'), messages: 2_310, since: ago(26) },
    { kind: 'EXPIRING', ...groupOf('analytics'), messages: 4_800, by: iso(NOW + 9 * HOUR) },
    { kind: 'STORAGE', cluster: refOf(payments), subject: 'artemis-b1', by: iso(NOW + 6 * DAY), usedPercent: 71 },
    { kind: 'STORAGE', cluster: refOf(CLUSTERS[2]), subject: 'rabbitmq-2', by: iso(NOW + 19 * DAY) },
  ],
  // The node that does not answer.
  storageNotKnown: 1,
  storageNotReported: 0,
  notChecked: 0,
  clustersNotChecked: 0,
  readersNotSeen: false,
  database: { by: iso(NOW + 64 * DAY), usedPercent: 58 },
};

// ── Alerts and changes ─────────────────────────────────────────────────────

export const firing: S['AlertFiringView'][] = [
  {
    seq: 9_041,
    ruleName: 'Backlog growing',
    subjectKey: 'subscription:ledger.postings',
    severity: 'WARNING',
    value: 61_218,
    at: 5.2,
  },
  {
    seq: 9_040,
    ruleName: 'Dead letters above 100',
    subjectKey: 'subscription:DLQ',
    severity: 'WARNING',
    value: 137,
    at: 2.1,
  },
  {
    seq: 9_039,
    ruleName: 'Node down',
    subjectKey: `node:${nodeId(payments, NODE_DOWN)}`,
    severity: 'CRITICAL',
    value: null,
    at: 6.6,
  },
]
  .map(({ at, ...alert }) => ({
    ...alert,
    ruleId: `0198c1a0-0000-7000-8000-00000000${alert.seq}`,
    clusterId: payments.id,
    startedAt: ago(at),
    resolvedAt: null,
  }))
  .sort((a, b) => b.startedAt.localeCompare(a.startedAt));

/** The alert whose page is captured: taken by somebody, on a queue that is still filling. */
export function alertDetail(seq: number): S['AlertDetailView'] | undefined {
  const alert = firing.find((f) => f.seq === seq);
  if (!alert) return undefined;
  const queue = alert.subjectKey.replace(/^.*subscription:/, '');
  return {
    alert: { ...alert, acknowledgedAt: ago(3.5), acknowledgedBy: 'nadia.rahimi' },
    subject: { label: `subscription ${queue}`, subscription: queue },
    rule: {
      id: alert.ruleId,
      clusterId: alert.clusterId,
      name: alert.ruleName,
      kind: 'METRIC_THRESHOLD',
      metric: 'openbroker.backlog',
      comparator: 'GT',
      threshold: 50_000,
      forSeconds: 60,
      severity: alert.severity,
      enabled: true,
      channelIds: [],
      sourceAvailable: true,
      createdAt: ago(40_000),
      updatedAt: ago(40_000),
      runbookUrl: 'https://wiki.example.org/runbooks/ledger-backlog',
    },
    owner: 'Ledger',
    notes: [
      { id: 1, at: ago(3.5), kind: 'ACKNOWLEDGED', author: 'nadia.rahimi', text: 'Looking at the consumers first.' },
      {
        id: 2,
        at: ago(1.4),
        kind: 'NOTE',
        author: 'nadia.rahimi',
        text: 'The posting service restarted with one worker instead of eight. Scaling it back.',
      },
    ],
    earlier: [
      { ...alert, seq: 8_812, startedAt: ago(8_700), resolvedAt: ago(8_683) },
      { ...alert, seq: 8_390, startedAt: ago(21_500), resolvedAt: ago(21_409) },
    ],
  };
}

/** What people changed on a cluster, as its audit trail lists it. */
export const auditOf = (name: string): S['AuditEventView'][] =>
  CHANGES.filter((c) => c.cluster === name).map((c) => ({
    id: c.id,
    ts: c.at,
    username: c.who,
    action: c.action,
    targetType: 'SUBSCRIPTION',
    targetName: c.target,
    outcome: c.outcome ?? 'SUCCESS',
    dryRun: false,
  }));

/** Broker notifications around the captured alert. */
export const NOTICES: S['BrokerEventView'][] = [
  {
    seq: 2,
    occurredAt: ago(6.4),
    receivedAt: ago(6.4),
    type: 'openbroker.consumer.created',
    destination: 'ledger.postings',
  },
  {
    seq: 1,
    occurredAt: ago(7.1),
    receivedAt: ago(7.1),
    type: 'openbroker.consumer.closed',
    destination: 'ledger.postings',
  },
];

const oldestFiring = firing[firing.length - 1].startedAt;

export const firingCounts: S['ClusterFiringCountView'][] = [
  { clusterId: payments.id, firing: firing.length, since: oldestFiring },
];

interface Change {
  id: number;
  cluster: ClusterName;
  at: string;
  who: string;
  action: string;
  target: string;
  outcome?: 'FAILURE' | 'PARTIAL';
}

const CHANGES: Change[] = [
  {
    id: 48_122,
    cluster: 'eu-west-artemis',
    at: ago(3, 48),
    who: 'nadia.rahimi',
    action: 'MOVE_MESSAGES',
    target: 'DLQ',
    outcome: 'PARTIAL',
  },
  {
    id: 48_119,
    cluster: 'eu-west-artemis',
    at: ago(10, 32),
    who: 'priya.raman',
    action: 'PAUSE_SUBSCRIPTION',
    target: 'direct-debit.collections',
  },
  {
    id: 48_113,
    cluster: 'us-east-kafka',
    at: ago(26),
    who: 'release-pipeline (API key)',
    action: 'UPDATE_TOPIC_CONFIG',
    target: 'orders',
  },
  {
    id: 48_107,
    cluster: 'eu-west-artemis',
    at: ago(58, 10),
    who: 'tomas.vidal',
    action: 'PAUSE_SUBSCRIPTION',
    target: 'payouts.scheduled',
  },
  {
    id: 48_090,
    cluster: 'ap-south-rabbitmq',
    at: ago(94),
    who: 'release-pipeline (API key)',
    action: 'CREATE_SUBSCRIPTION',
    target: 'vouchers.redeem',
  },
  {
    id: 48_071,
    cluster: 'eu-west-artemis',
    at: ago(151),
    who: 'nadia.rahimi',
    action: 'UPDATE_ALERT_RULE',
    target: 'Backlog growing',
  },
  {
    id: 48_066,
    cluster: 'us-east-kafka',
    at: ago(203),
    who: 'jonas.weber',
    action: 'DELETE_GROUP',
    target: 'orders-replay',
    outcome: 'FAILURE',
  },
  {
    id: 48_052,
    cluster: 'eu-north-activemq',
    at: ago(287),
    who: 'jonas.weber',
    action: 'PURGE_SUBSCRIPTION',
    target: 'reports.nightly',
  },
];

// ── The dashboard ──────────────────────────────────────────────────────────

const exact = (value: number, reason: string | null = null): S['Measure'] => ({ value, accuracy: 'EXACT', reason });
const depthOf = (c: Cluster) => sum(c.rows.map((r) => r.depth));
const inFlightOf = (c: Cluster) => sum(c.rows.map((r) => r.delivering ?? 0));
const consumersOf = (c: Cluster) => sum(c.rows.map((r) => r.consumers));
const LAG = 'Apache Kafka reports an estimated backlog.';

function deadLetters(c: Cluster): S['DeadLetters'] {
  if (declaresDeadLetters(c)) {
    const count = c.rows.find((r) => r.name.endsWith('DLQ'))?.depth ?? 0;
    return { state: 'OK', count, reason: null, expired: c.ledger === 'artemis' ? 0 : null };
  }
  const reason = 'This system declares no dead-letter destinations or topics.';
  return { state: 'NOT_APPLICABLE', count: null, reason };
}

function clusterRow(c: Cluster): S['ClusterRow'] {
  const stalled = c === payments || c === events ? stalledRows(c).length : 0;
  const alerts = c === payments ? firing.length : 0;
  return {
    id: c.id,
    name: c.name,
    environmentId: c.environmentId,
    health: degraded(c) ? 'DEGRADED' : 'OK',
    healthCause: degraded(c) ? CAUSE : null,
    healthNotes: degraded(c) ? [CAUSE] : [],
    healthNotesTruncated: 0,
    reachability: degraded(c) ? 'PARTIAL' : 'REACHABLE',
    lastSeenAt: ago(0, 4),
    freshness: { asOf: ago(0, 4), state: 'LIVE', reason: null },
    nodes: { total: c.nodes.length, reachable: answering(c) },
    backlog: c === events ? { value: depthOf(c), accuracy: 'ESTIMATE', reason: LAG } : exact(depthOf(c)),
    inFlight:
      c === events
        ? { value: null, accuracy: 'UNAVAILABLE', reason: 'Not reported by Apache Kafka.' }
        : exact(inFlightOf(c)),
    consumers: consumersOf(c),
    subscriptions: c.rows.length,
    rate: rateOf(c),
    deadLetters: deadLetters(c),
    firingAlerts: alerts,
    stalledSubscriptions: stalled,
    needsAttention: degraded(c) || alerts > 0 || stalled > 0,
    arriving: flowOf(c, 'openbroker.enqueued'),
    leaving: flowOf(c, 'openbroker.acknowledged'),
    silentNodes: silentNodes(c),
  };
}

const clusterRows = CLUSTERS.map(clusterRow);
const everyRow = CLUSTERS.flatMap((c) => subscriptions(c).map((subscription) => ({ c, subscription })));
const byDepth = [...everyRow].sort((a, b) => (b.subscription.backlog.value ?? 0) - (a.subscription.backlog.value ?? 0));
const TOP = 10;

const stalledOf = (c: Cluster): S['AttentionItem'] => {
  const n = stalledRows(c).length;
  return {
    kind: 'STALLED_SUBSCRIPTIONS',
    severity: 'warning',
    clusterId: c.id,
    clusterName: c.name,
    subject: c.name,
    words: `${n} ${n === 1 ? 'subscription has' : 'subscriptions have'} stalled`,
    since: null,
    sinceKind: null,
    target: { view: 'cluster', id: c.id },
  };
};

export const estateOverview: S['Overview'] = {
  asOf: ago(0, 6),
  partial: false,
  partialReasons: [],
  totals: {
    clusters: CLUSTERS.length,
    health: {
      ok: clusterRows.filter((c) => !c.needsAttention).length,
      degraded: clusterRows.filter((c) => c.health === 'DEGRADED').length,
      critical: 0,
      unknown: 0,
      unreachable: 0,
      needsAttention: clusterRows.filter((c) => c.needsAttention).length,
    },
    nodes: {
      total: sum(CLUSTERS.map((c) => c.nodes.length)),
      reachable: sum(CLUSTERS.map(answering)),
      accuracy: 'EXACT',
      reason: null,
    },
    backlog: { value: sum(CLUSTERS.map(depthOf)), accuracy: 'ESTIMATE', reason: LAG },
    inFlight: exact(
      sum(CLUSTERS.map(inFlightOf)),
      'Excludes 1 cluster whose system does not report messages in flight.',
    ),
    consumers: exact(sum(CLUSTERS.map(consumersOf))),
    deadLetters: exact(
      sum(clusterRows.map((c) => c.deadLetters.count ?? 0)),
      'Excludes 2 clusters whose system keeps no dead letters in queues.',
    ),
    expired: exact(0),
    firingAlerts: { state: 'OK', count: firing.length, clusters: 1, reason: null },
  },
  systems: CLUSTERS.map((c, i) => ({ system: c.system, clusters: [clusterRows[i]] })),
  clustersTruncated: 0,
  environments: environments.map(({ id, name }) => ({ id, name })),
  attention: {
    items: [
      {
        kind: 'CLUSTER_DEGRADED',
        severity: 'warning',
        clusterId: payments.id,
        clusterName: payments.name,
        subject: payments.name,
        words: `Degraded: ${CAUSE}`,
        since: iso(OUTAGE),
        sinceKind: 'FIRST_SEEN',
        target: { view: 'cluster', id: payments.id },
      },
      {
        kind: 'ALERT',
        severity: 'warning',
        clusterId: payments.id,
        clusterName: payments.name,
        subject: payments.name,
        words: `${firing.length} alerts firing`,
        since: oldestFiring,
        sinceKind: 'EXACT',
        target: { view: 'alerts', id: payments.id },
      },
      ...[payments, events].filter((c) => stalledRows(c).length > 0).map(stalledOf),
      ...arrivingRows(payments).map((h): S['AttentionItem'] => ({
        kind: 'DEAD_LETTERS_ARRIVING',
        severity: 'warning',
        clusterId: payments.id,
        clusterName: payments.name,
        subject: h.name,
        words: arrivingWords(h),
        since: null,
        sinceKind: null,
        target: { view: 'cluster', id: payments.id },
      })),
    ],
    truncated: 0,
  },
  topBacklogs: {
    items: byDepth.slice(0, TOP).map(({ c, subscription }) => estateRow(c, subscription)),
    truncated: byDepth.filter(({ subscription: s }) => (s.backlog.value ?? 0) > 0).length - TOP,
  },
  stalled: {
    items: [events, payments]
      .flatMap((c) => stalledRows(c).map((h) => ({ c, h })))
      .map(({ c, h }) => ({
        cluster: refOf(c),
        subscriptionId: h.subscription,
        name: h.name,
        verdict: h.verdict,
        cause: h.cause,
        depth: h.depth,
        consumers: h.consumers,
      })),
    truncated: 0,
  },
  recentChanges: {
    state: 'OK',
    reason: null,
    items: CHANGES.map((change) => ({
      id: change.id,
      ts: change.at,
      clusterId: CLUSTER_IDS[change.cluster],
      clusterName: change.cluster,
      username: change.who,
      action: change.action,
      targetName: change.target,
      outcome: change.outcome ?? 'SUCCESS',
    })),
  },
  alertingEnabled: true,
  consumerHealthEnabled: true,
  troubled: {
    items: byDepth
      .map(({ c, subscription }) => ({
        ...estateRow(c, subscription),
        alerts: firing
          .filter((a) => a.clusterId === c.id && a.subjectKey === `subscription:${subscription.name}`)
          .map((a) => a.seq),
      }))
      .filter((t) => t.alerts.length > 0 || ['NO_CONSUMERS', ARRIVING].includes(t.standing?.verdict ?? ''))
      .sort((a, b) => Number(a.standing?.verdict === ARRIVING) - Number(b.standing?.verdict === ARRIVING)),
    truncated: 0,
  },
};

export const estateSubscriptions: S['EstateSubscriptionView'][] = everyRow.map(({ c, subscription }) => ({
  cluster: refOf(c),
  subscription,
}));

// ── The payments cluster's overview ────────────────────────────────────────

const source = (id: string, label: string): S['OverviewSourceStatus'] => ({
  id,
  label,
  state: 'OK',
  reason: null,
  permission: null,
});

const alertSubject = (a: S['AlertFiringView']) => `${a.ruleName} · ${a.subjectKey}`;

/** A count read from the nodes that answered is a floor, and says so. */
const floor = {
  accuracy: 'ESTIMATE',
  atLeast: true,
  reason: `Read from ${answering(payments)} of ${payments.nodes.length} nodes.`,
} as const;

const paymentsRate = rateOf(payments);

const actionWords = (action: string) => {
  const words = action.replaceAll('_', ' ').toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
};
const OUTCOME = { FAILURE: 'FAILED', PARTIAL: 'PARTIAL' } as const;

const activity: S['OverviewActivityItem'][] = [
  ...CHANGES.filter((change) => change.cluster === payments.name).map((change): S['OverviewActivityItem'] => ({
    id: `changes:${change.id}`,
    source: 'changes',
    kind: 'CHANGE',
    at: change.at,
    words: `${actionWords(change.action)} ${change.target}`,
    actor: change.who,
    outcome: change.outcome ? OUTCOME[change.outcome] : 'SUCCEEDED',
    path: `audit?event=${change.id}`,
    action: change.action,
    target: change.target,
  })),
  ...firing.map((a): S['OverviewActivityItem'] => ({
    id: `alerts:${a.seq}:fired`,
    source: 'alerts',
    kind: 'ALERT_FIRED',
    at: a.startedAt,
    words: `${alertSubject(a)} fired`,
    actor: null,
    outcome: null,
    path: 'alerts',
  })),
].sort((a, b) => b.at.localeCompare(a.at));

function overviewNode(node: string): S['OverviewNode'] {
  const down = isDown(node);
  return {
    id: nodeId(payments, node),
    name: node,
    role: standsBy(payments, node) ? 'Backup' : 'Primary',
    tone: down ? 'DANGER' : 'OK',
    state: down ? 'Unreachable' : standsBy(payments, node) ? 'Standing by' : 'Serving',
    version: payments.version,
    versionReason: null,
    answered: !down,
  };
}

export const paymentsOverview: S['ClusterOverviewView'] = {
  clusterId: payments.id,
  system: payments.system,
  asOf: ago(0, 6),
  partial: false,
  partialReasons: [],
  health: {
    verdict: 'DEGRADED',
    level: 'DEGRADED',
    reachability: 'PARTIAL',
    nodes: { answered: answering(payments), total: payments.nodes.length },
    notes: [CAUSE],
    notesTruncated: 0,
    since: iso(OUTAGE),
    sinceKind: 'FIRST_SEEN',
    lastSeenAt: ago(0, 4),
    freshness: { asOf: ago(0, 4), state: 'LIVE', reason: null },
    action: { key: 'TOPOLOGY', label: 'Open Topology', path: 'topology' },
    credentialRejections: [],
    silentNodes: silentNodes(payments),
  },
  attention: {
    state: 'OK',
    items: [
      ...firing
        .filter((a) => a.severity === 'CRITICAL')
        .concat(firing.filter((a) => a.severity !== 'CRITICAL').reverse())
        .map((a): S['OverviewAttentionItem'] => ({
          id: `alerts:${a.seq}`,
          source: 'alerts',
          sourceLabel: 'Alerts',
          severity: a.severity === 'CRITICAL' ? 'CRITICAL' : 'WARNING',
          subject: alertSubject(a),
          words: a.value == null ? 'Firing' : `Firing, value ${a.value}`,
          since: a.startedAt,
          sinceKind: 'EXACT',
          path: 'alerts',
        })),
      ...stalledRows(payments).map((h): S['OverviewAttentionItem'] => ({
        id: `stalled:${h.subscription}`,
        source: 'stalled',
        sourceLabel: 'Stalled subscriptions',
        severity: 'WARNING',
        subject: h.name,
        words: h.cause,
        since: null,
        sinceKind: null,
        path: `subscriptions?subscription=${encodeURIComponent(h.subscription)}`,
      })),
      ...arrivingRows(payments).map((h): S['OverviewAttentionItem'] => ({
        id: `new-dead-letters:${h.subscription}`,
        source: 'new-dead-letters',
        sourceLabel: 'New dead letters',
        severity: 'WARNING',
        subject: h.name,
        words: arrivingWords(h),
        since: null,
        sinceKind: null,
        path: 'subscriptions',
      })),
    ],
    truncated: 0,
    sources: [
      source('system', payments.system.name),
      source('alerts', 'Alerts'),
      source('stalled', 'Stalled subscriptions'),
      source('new-dead-letters', 'New dead letters'),
    ],
  },
  figures: {
    state: 'OK',
    shared: [
      figure('nodes', 'Nodes answered', {
        value: answering(payments),
        of: payments.nodes.length,
        tone: 'WARN',
        path: 'topology',
      }),
      figure('backlog', 'Messages waiting', {
        value: depthOf(payments),
        unit: 'MESSAGES',
        path: 'subscriptions',
        ...floor,
      }),
      figure('in-flight', 'In flight', {
        value: inFlightOf(payments),
        unit: 'MESSAGES',
        path: 'subscriptions',
        ...floor,
      }),
      figure('consumers', 'Consumers', { value: consumersOf(payments), path: 'subscriptions', ...floor }),
      figure('rate', 'Messages added', {
        value: paymentsRate.points[paymentsRate.points.length - 1].value,
        unit: 'PER_SECOND',
        path: 'metrics',
      }),
      figure('dead-letters', 'Dead letters', {
        value: deadLetters(payments).count,
        tone: 'WARN',
        path: 'dead-letters',
        ...floor,
      }),
      figure('firing-alerts', 'Firing alerts', { value: firing.length, tone: 'WARN', path: 'alerts' }),
    ],
    system: [
      figure('serving', 'Serving', { value: serving(payments).length, path: 'topology' }),
      figure('splitBrain', 'Split brain', { path: 'topology' }),
      figure('replicationBehind', 'Replication behind', { path: 'topology' }),
      figure('unmanaged', 'Without a management URL', { path: 'topology' }),
    ],
    rate: paymentsRate,
    arriving: flowOf(payments, 'openbroker.enqueued'),
    leaving: flowOf(payments, 'openbroker.acknowledged'),
  },
  activity: {
    state: 'OK',
    items: activity,
    sources: [source('changes', 'Console changes'), source('alerts', 'Alerts'), source('events', 'Broker events')],
  },
  nodes: {
    clusterWide: false,
    state: 'OK',
    reason: null,
    items: [...payments.nodes].sort((a, b) => Number(isDown(b)) - Number(isDown(a))).map(overviewNode),
    truncated: 0,
  },
};

// ── The newest records of the topic orders ─────────────────────────────────

const PRODUCTS = [
  ['MUG-0412', 'Stoneware mug, slate', 1_450],
  ['LMP-2210', 'Desk lamp, brass', 8_900],
  ['NTB-0077', 'Dotted notebook A5', 1_290],
  ['CHR-1180', 'Oak dining chair', 14_900],
  ['TWL-0331', 'Linen tea towel, set of 2', 1_800],
  ['PLT-0915', 'Dinner plate, sand', 1_650],
  ['RUG-3004', 'Wool rug 160 x 230', 32_900],
  ['KNF-0220', 'Bread knife', 3_950],
] as const;
const STATUSES = ['placed', 'placed', 'placed', 'paid', 'paid', 'packed', 'cancelled'];
const CITIES = [
  ['Utrecht', 'NL', '3511 LN'],
  ['Porto', 'PT', '4050-253'],
  ['Leeds', 'GB', 'LS1 4DY'],
  ['Graz', 'AT', '8010'],
  ['Aarhus', 'DK', '8000'],
];
const RECORDS = 60;
const PARTITIONS = 6;
/** The offset of the oldest record shown, by partition. */
const FIRST_OFFSET = [184_207, 183_954, 185_310, 184_466, 183_702, 184_891];
const PREVIEW = 256;
const pick = <T>(from: readonly T[], seed: number): T => from[Math.floor(chance(seed) * from.length)];

/** The whole body of each record, which the list holds only the start of. */
const bodies = new Map<string, string>();

function orderRecords(): S['MessageSummaryView'][] {
  const next = [...FIRST_OFFSET];
  const bytes = new TextEncoder();
  return Array.from({ length: RECORDS }, (_, i) => {
    // 1.6 records a second, the newest just now.
    const at = NOW - Math.round((RECORDS - 1 - i) * 625 + 300 * chance(i + 400));
    const key = `ord-${482_130 + i * 3 + Math.floor(chance(i) * 3)}`;
    const partition = Math.floor(chance(i + 90) * PARTITIONS);
    const position = String(next[partition]++);
    const status = pick(STATUSES, i + 10);
    const lines = Array.from({ length: 1 + Math.floor(chance(i + 20) ** 2 * 7) }, (_line, n) => {
      const [sku, title, price] = pick(PRODUCTS, i * 5 + n + 30);
      return { sku, title, quantity: 1 + Math.floor(chance(i * 3 + n) * 3), unitPrice: price };
    });
    const [city, country, postcode] = pick(CITIES, i + 60);
    const body = JSON.stringify({
      orderId: key,
      status,
      placedAt: iso(at - 40),
      customer: {
        id: `cus-${20_000 + Math.floor(chance(i + 50) * 9_000)}`,
        tier: pick(['standard', 'standard', 'plus'], i + 51),
      },
      total: { amount: sum(lines.map((l) => l.quantity * l.unitPrice)), currency: country === 'GB' ? 'GBP' : 'EUR' },
      lines,
      ship: { city, country, postcode },
    });
    bodies.set(`${partition}:${position}`, body);
    const headers: S['HeaderView'][] = [
      { name: 'event-type', value: `order.${status}`, encoding: 'TEXT', masked: false },
      { name: 'schema-version', value: '7', encoding: 'TEXT', masked: false },
      {
        name: 'trace-id',
        value: Math.floor(chance(i + 70) * 2 ** 48)
          .toString(16)
          .padStart(12, '0'),
        encoding: 'TEXT',
        masked: false,
      },
      ...(i % 4 === 0 ? [{ name: 'source', value: 'storefront', encoding: 'TEXT' as const, masked: false }] : []),
    ];
    return {
      position,
      partition,
      type: null,
      durable: null,
      priority: null,
      timestamp: at,
      expiration: null,
      size: bytes.encode(body).length,
      groupId: null,
      correlationId: null,
      bodyPreview: body.slice(0, PREVIEW),
      bodyTruncated: body.length > PREVIEW,
      propertyCount: 0,
      redactions: [],
      tombstone: false,
      key,
      keyEncoding: 'TEXT',
      headerCount: headers.length,
      headers,
      decoded: null,
      decodedKey: null,
    };
  });
}

export const orders: S['MessagePageView'] = {
  data: orderRecords(),
  page: 1,
  pageSize: 200,
  count: null,
  countUnavailable: 'A partitioned log has no message count.',
  hasNext: false,
  node: null,
  log: {
    partition: null,
    start: 0,
    end: 0,
    next: null,
    retentionMoved: false,
    uncommittedHidden: true,
    subscriptionPosition: null,
    resume: [],
  },
  truncated: false,
  notice: null,
  filterDialect: 'rahdar',
  scan: null,
  bound: null,
};

/** One record read by itself, with all of its body. */
export function orderRecord(partition: string | null, position: string): S['MessageDetailView'] | undefined {
  const row = orders.data.find((m) => String(m.partition) === partition && m.position === position);
  const body = bodies.get(`${partition}:${position}`);
  if (!row || !body) return undefined;
  return {
    position,
    size: row.size ?? 0,
    timestamp: row.timestamp,
    body,
    bodyEncoding: 'TEXT',
    bodyTruncated: false,
    stringProperties: {},
    intProperties: {},
    longProperties: {},
    doubleProperties: {},
    booleanProperties: {},
    binaryProperties: [],
    redactions: [],
    withheld: [],
    tombstone: false,
    key: row.key,
    keyEncoding: row.keyEncoding,
    headers: row.headers ?? [],
  };
}

/** The resource whose messages `orders` are. */
export const ORDERS_RESOURCE = BROWSED;
