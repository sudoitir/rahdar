import type { ConnectionCheck } from './api.ts';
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
export const GATE_PREFIX = 'version-gate:';
