import { activeMqEmpty, activeMqFieldsOf, type ActiveMqFields } from '../activemqConnection.ts';
import type { SaslMechanism, SecurityProtocol } from '../api.ts';
import { ARTEMIS_EMPTY, newSeedRow, type ArtemisFields } from '../artemisConnection.ts';
import { KAFKA_EMPTY, MECHANISMS, PROTOCOLS, type KafkaFields } from '../kafkaConnection.ts';
import { RABBITMQ_EMPTY, type RabbitMqFields } from '../rabbitmqConnection.ts';
import { IDENTITY_EMPTY, type IdentityValues } from './types.ts';

type Json = Record<string, unknown>;

/** What the address of the registration page may fill in, as an assistant prepares it. */
export interface RegisterSearch {
  system?: string;
  name?: string;
  description?: string;
  connection?: Json;
}

const isObject = (value: unknown): value is Json =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

/** The router reads a name such as `2026` as a number. */
const text = (value: unknown): string =>
  typeof value === 'string' || typeof value === 'number' ? String(value).trim() : '';
const object = (value: unknown): Json => (isObject(value) ? value : {});
const list = (value: unknown): unknown[] => (Array.isArray(value) ? value : []);
const lines = (value: unknown): string => list(value).map(text).filter(Boolean).join('\n');

export function registerSearch(raw: Json): RegisterSearch {
  const name = text(raw.name);
  const description = text(raw.description);
  return {
    ...(typeof raw.system === 'string' && raw.system ? { system: raw.system } : {}),
    ...(name ? { name } : {}),
    ...(description ? { description } : {}),
    ...(isObject(raw.connection) ? { connection: raw.connection } : {}),
  };
}

export const isPrepared = (search: RegisterSearch): boolean => search.connection !== undefined;

const identity = (search: RegisterSearch): IdentityValues => ({
  ...IDENTITY_EMPTY,
  name: search.name ?? '',
  description: search.description ?? '',
});

// Each of these names the fields it takes, so a password or a certificate in the address never reaches the form.

export function kafkaDraft(search: RegisterSearch): KafkaFields & IdentityValues {
  const c = object(search.connection);
  const credentials = object(c.credentials);
  const oauth = object(credentials.oauth);
  const protocol = PROTOCOLS.find((p) => p.value === c.securityProtocol)?.value;
  const mechanism = MECHANISMS.find((m) => m === c.saslMechanism);
  return {
    ...KAFKA_EMPTY,
    ...identity(search),
    bootstrap: lines(c.bootstrapServers),
    securityProtocol: protocol ?? ('PLAINTEXT' satisfies SecurityProtocol),
    saslMechanism: mechanism ?? ('' satisfies SaslMechanism | ''),
    username: text(credentials.username),
    oauthTokenUrl: text(oauth.tokenUrl),
    oauthClientId: text(oauth.clientId),
    oauthScope: text(oauth.scope),
    clientId: text(c.clientId),
    registryKind: c.registryKind === 'confluent' || text(c.registryUrl) ? 'confluent' : 'none',
    registryUrl: text(c.registryUrl),
    connectUrl: text(c.connectUrl),
  };
}

export function rabbitMqDraft(search: RegisterSearch): RabbitMqFields & IdentityValues {
  const c = object(search.connection);
  return {
    ...RABBITMQ_EMPTY,
    ...identity(search),
    managementUrls: lines(c.managementUrls),
    amqpEndpoints: lines(c.amqpEndpoints),
    username: text(object(c.credentials).username),
    eventVhost: text(c.eventVhost),
  };
}

export function activeMqDraft(search: RegisterSearch): ActiveMqFields & IdentityValues {
  const c = object(search.connection);
  const nodes = list(c.nodes)
    .filter(isObject)
    .map((n) => ({
      name: text(n.name),
      openwireUrl: text(n.openwireUrl),
      jolokiaUrl: text(n.jolokiaUrl),
      storeGroup: text(n.storeGroup) || null,
    }));
  const empty = activeMqEmpty();
  const rows = nodes.length
    ? activeMqFieldsOf({ nodes, secretStored: false, watchIntervalSeconds: 0 }).nodes
    : empty.nodes;
  return { ...empty, ...identity(search), nodes: rows, username: text(object(c.credentials).username) };
}

export function artemisDraft(search: RegisterSearch): ArtemisFields & IdentityValues {
  const c = object(search.connection);
  const [first = '', ...more] = list(c.seedUrls).map(text).filter(Boolean);
  return {
    ...ARTEMIS_EMPTY,
    ...identity(search),
    seed: first,
    moreSeeds: more.map((url) => newSeedRow(url)),
    username: text(object(c.credentials).username),
    coreUsername: text(object(c.coreCredentials).username),
    pattern: text(c.managementUrlPattern),
  };
}
