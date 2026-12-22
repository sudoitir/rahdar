import { GROUP_STATES, GROUP_TYPES } from './words.ts';

export interface GroupsSearch {
  q?: string;
  type?: string;
  state?: string;
}

/** The address's filter, each member only when it names a value the list knows. */
export function validateGroupsSearch(raw: Record<string, unknown>): GroupsSearch {
  const out: GroupsSearch = {};
  if (typeof raw.q === 'string' && raw.q) out.q = raw.q;
  if ((GROUP_TYPES as readonly string[]).includes(String(raw.type))) out.type = String(raw.type);
  if ((GROUP_STATES as readonly string[]).includes(String(raw.state))) out.state = String(raw.state);
  return out;
}

const RESET_TARGETS = ['earliest', 'latest', 'time', 'offset'] as const;

export interface ResetSearch {
  to?: (typeof RESET_TARGETS)[number];
  /** The offset, or the time as an ISO instant. */
  value?: string;
  /** The topics to move; absent for all of them. */
  topics?: string[];
  /** The operation that moved them: the page then follows the group. */
  done?: string;
}

/** The reset address: where to move, so a link opens the same preview, and what ran. */
export function validateResetSearch(raw: Record<string, unknown>): ResetSearch {
  const out: ResetSearch = {};
  const to = RESET_TARGETS.find((target) => target === raw.to);
  if (to) out.to = to;
  if (to === 'offset' && /^\d+$/.test(String(raw.value))) out.value = String(raw.value);
  if (to === 'time' && typeof raw.value === 'string' && !Number.isNaN(Date.parse(raw.value))) out.value = raw.value;
  if (Array.isArray(raw.topics)) {
    const topics = raw.topics.filter((topic): topic is string => typeof topic === 'string' && topic !== '');
    if (topics.length > 0) out.topics = topics;
  }
  if (typeof raw.done === 'string' && raw.done) out.done = raw.done;
  return out;
}

export interface AclSearch {
  principal?: string;
  resource?: string;
}

export function validateAclSearch(raw: Record<string, unknown>): AclSearch {
  const out: AclSearch = {};
  if (typeof raw.principal === 'string' && raw.principal) out.principal = raw.principal;
  if (typeof raw.resource === 'string' && raw.resource) out.resource = raw.resource;
  return out;
}

export interface QuotasSearch {
  type?: string;
  name?: string;
}

/** The quotas address's filter: the kind of entity and a name to match. */
export function validateQuotasSearch(raw: Record<string, unknown>): QuotasSearch {
  const out: QuotasSearch = {};
  if (raw.type === 'user' || raw.type === 'client-id' || raw.type === 'ip') out.type = raw.type;
  if (typeof raw.name === 'string' && raw.name) out.name = raw.name;
  return out;
}

export interface ConnectSearch {
  state?: string;
  q?: string;
}

/** The connectors address's filter: a state and a name to match. */
export function validateConnectSearch(raw: Record<string, unknown>): ConnectSearch {
  const out: ConnectSearch = {};
  if (typeof raw.state === 'string' && raw.state) out.state = raw.state.toUpperCase();
  if (typeof raw.q === 'string' && raw.q) out.q = raw.q;
  return out;
}

export interface ReplicationSearch {
  topic?: string;
}

/** The replication address's topic filter, kept only when it names one. */
export interface SchemasSearch {
  tab?: 'subjects' | 'bindings';
  q?: string;
}

/** The open section and the subject filter, each only when it names a value the page knows. */
export function validateSchemasSearch(raw: Record<string, unknown>): SchemasSearch {
  const out: SchemasSearch = {};
  if (raw.tab === 'subjects' || raw.tab === 'bindings') out.tab = raw.tab;
  if (typeof raw.q === 'string' && raw.q) out.q = raw.q;
  return out;
}

export function validateReplicationSearch(raw: Record<string, unknown>): ReplicationSearch {
  const out: ReplicationSearch = {};
  if (typeof raw.topic === 'string' && raw.topic) out.topic = raw.topic;
  return out;
}
