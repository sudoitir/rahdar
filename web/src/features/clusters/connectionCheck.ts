import type { ConnectionCheck, EndpointReach } from './api.ts';
import { nodeName } from './checkColumns.tsx';

/** Whether a check says the cluster may be registered: nothing failed, it is new and some node answered. */
export function checkPassed(check: ConnectionCheck): boolean {
  return (
    !check.failure &&
    check.supported &&
    !check.alreadyRegistered &&
    !twoServing(check) &&
    check.nodes.some((n) => n.outcome === 'OK')
  );
}

/**
 * Whether the check found two nodes of one store both serving: registering that would hold two live brokers on one
 * store, so it is refused whatever else passed.
 */
export function twoServing(check: ConnectionCheck): boolean {
  return check.failure?.cause === 'two-serving' || check.nodes.filter((n) => n.serving === 'ACTIVE').length >= 2;
}

/** The nodes a check did not reach, which register the cluster degraded. */
export function unreachedNodes(check: ConnectionCheck): string[] {
  return check.nodes
    .filter((n) => n.outcome === 'UNREACHABLE')
    .map((n) => nodeName(n) + ` (${n.address ?? 'address not learned'})`);
}

/** The accounts a check found rejected, one sentence each: saving would make them worse. */
export function rejectedAccounts(check: ConnectionCheck): string[] {
  return check.nodes.flatMap((n) => {
    const found: string[] = [];
    if (n.artemis?.management === 'REJECTED') found.push(`${n.id} rejected the management account`);
    if (n.artemis?.core === 'REJECTED') found.push(`${n.id} rejected the Core account`);
    return found;
  });
}

/** What a Kafka cluster loses without the service at an endpoint; the brokers work without either. */
const SERVICE_LOSS: Record<string, { name: string; loss: string }> = {
  SCHEMA_REGISTRY: { name: 'Schema Registry', loss: 'schemas' },
  CONNECT: { name: 'Kafka Connect', loss: 'connectors' },
};

/** Whether an endpoint is a service beside the brokers rather than a way to reach them. */
export const isService = (e: EndpointReach): boolean => e.plane in SERVICE_LOSS;

/** The services a check could not use, in one notice; the endpoint rows say why. Null when there are none. */
export function failedServices(check: ConnectionCheck): { title: string; words: string } | null {
  const failed = (check.endpoints ?? []).flatMap((e) => (e.outcome === 'OK' ? [] : (SERVICE_LOSS[e.plane] ?? [])));
  if (failed.length === 0) return null;
  const lost = failed.map((s) => s.loss).join(' and ');
  return {
    title: `${failed.map((s) => s.name).join(' and ')} cannot be used`,
    words: `You can still register the cluster. Its ${lost} stay unavailable until this is fixed.`,
  };
}

/** What the check already says in the endpoints, or in a field left empty: neither is a right the account lacks. */
export const SERVICE_CAPABILITIES: ReadonlySet<string> = new Set(['kafka.schema-registry', 'kafka.connect']);

const SYSTEM_NAMES: Record<string, string> = {
  kafka: 'Apache Kafka',
  rabbitmq: 'RabbitMQ',
  artemis: 'Apache ActiveMQ Artemis',
  activemq: 'Apache ActiveMQ Classic',
};

/** A system's name for the check's version line. */
export const systemWords = (id: string): string => SYSTEM_NAMES[id] ?? id;

/** The nodes that run a release newer than Rahdar has been tested against (ADR-0142): accepted, with a warning. */
export function untestedNodes(check: ConnectionCheck): { id: string; version: string }[] {
  return check.nodes.flatMap((n) =>
    n.version?.support === 'NEWER_THAN_TESTED' ? [{ id: n.id, version: n.version.text }] : [],
  );
}

/** A version gate is listed among the access findings as `version-gate:<feature>`; this is its feature. */
const GATE_PREFIX = 'version-gate:';

const CAPABILITY_NAMES: Record<string, string> = {
  'management.read': 'Read the cluster',
  'management.write': 'Change the cluster',
  notifications: 'Broker events',
  'messages.browse': 'Browse messages',
  'messages.send': 'Send messages',
  'messages.receive': 'Receive messages',
  'messages.move': 'Move messages',
  'messages.copy': 'Copy messages',
  'messages.delete': 'Delete messages',
};

/** A capability in words. One without a name of its own reads as its id does: `kafka.fenced-brokers` is "Fenced brokers". */
export function capabilityName(id: string): string {
  const known = CAPABILITY_NAMES[id];
  if (known) return known;
  const words = id
    .replace(GATE_PREFIX, '')
    .replace(/^(kafka|rabbitmq|artemis|activemq)\./, '')
    .replaceAll(/[-._]/g, ' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}
