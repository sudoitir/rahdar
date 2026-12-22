import { FEATURE } from '../kernel/clusterFeatureIds.ts';
import type { components } from '../kernel/api/schema.d.ts';

type Features = components['schemas']['ClusterFeaturesView'];
type Entry = components['schemas']['FeatureEntryView'];
type State = Entry['state'];

/**
 * A cluster's ledger for a test: the features named here, in the state given, and nothing else. A feature the ledger does
 * not list makes no claim, so a screen offers it; a test names only the features it is about.
 */
export function ledger(
  states: Record<string, State | Partial<Entry>> = {},
  over: Partial<Features> = {},
  system: 'artemis' | 'kafka' | 'rabbitmq' | 'activemq' = 'artemis',
): Features {
  // The server always says what cannot exist on the cluster's system; a test cluster says it too.
  states = { ...notApplicableOn(system), ...states };
  return {
    revision: 1,
    assessedAt: '2026-12-12T10:00:00Z',
    stale: false,
    pending: false,
    redacted: false,
    entries: Object.entries(states).map(([id, s]) => entryOf(id, s)),
    ...over,
  };
}

export function entryOf(id: string, s: State | Partial<Entry>): Entry {
  const partial = typeof s === 'string' ? { state: s } : s;
  return {
    id,
    label: id,
    group: 'messaging',
    access: 'READ',
    state: 'AVAILABLE',
    reason: '',
    remedy: null,
    nodes: [],
    ...partial,
  } as Entry;
}

/** A cluster summary's feature states, by id, from the same description. */
export function stateMap(states: Record<string, State> = {}): Record<string, State> {
  return states;
}

const SYSTEMS = ['artemis', 'kafka', 'rabbitmq', 'activemq'] as const;
const ARTEMIS_ONLY: string[] = [FEATURE.routing, FEATURE.routingManage, FEATURE.requestReply, FEATURE.sqlIndex];
/** What each system's kinds lack (resource classes it has no resource of), and the checks it does not have. */
const KINDS_LACK: Record<(typeof SYSTEMS)[number], string[]> = {
  artemis: [],
  activemq: [FEATURE.setupReview],
  kafka: [FEATURE.resourcesConnections, FEATURE.transfersToQueues, FEATURE.messagesMove, FEATURE.messagesDelete],
  rabbitmq: [FEATURE.resourcesProducers, FEATURE.deadLetters, FEATURE.transfers, FEATURE.setupReview],
};

/** The features that cannot exist on a cluster of this system: those of the other systems, and of kinds it lacks. */
function notApplicableOn(system: (typeof SYSTEMS)[number]): Record<string, State> {
  const out: Record<string, State> = {};
  for (const id of Object.values(FEATURE)) {
    const owner = SYSTEMS.find((s) => id === s || id.startsWith(s + '.') || id === 'system.' + s);
    if ((owner && owner !== system) || (ARTEMIS_ONLY.includes(id) && system !== 'artemis')) out[id] = 'NOT_APPLICABLE';
  }
  for (const id of KINDS_LACK[system]) out[id] = 'NOT_APPLICABLE';
  return out;
}
