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

/**
 * One address in plain ASCII, or nothing. A field shows only the start of a long line, so a second address after a run
 * of spaces would get the password unseen, and other letters can look like the ones the reader expects.
 */
const address = (value: unknown): string => {
  const one = text(value);
  return /^[\x21-\x7e]+$/.test(one) && !/[,;@\\]/.test(one) ? one : '';
};
const addresses = (value: unknown): string[] => list(value).map(address).filter(Boolean);
const lines = (value: unknown): string => addresses(value).join('\n');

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

function hostOf(value: string): string {
  const authority = value.replace(/^[a-z][a-z0-9+.-]*:\/\//i, '').split(/[/?#]/)[0] ?? '';
  try {
    return new URL(`http://${authority}`).hostname;
  } catch {
    return authority;
  }
}

/** Every host the link filled in, for the reader to check in one place: a field may be too narrow to show the end of one. */
export function preparedHosts(search: RegisterSearch): string[] {
  const c = object(search.connection);
  const nodes = list(c.nodes).map(object);
  const pattern = address(c.managementUrlPattern);
  const all = [
    ...[c.bootstrapServers, c.managementUrls, c.amqpEndpoints, c.seedUrls].flatMap(addresses),
    ...nodes.flatMap((n) => [address(n.openwireUrl), address(n.jolokiaUrl)]),
    address(object(object(c.credentials).oauth).tokenUrl),
    address(c.registryUrl),
    address(c.connectUrl),
    /^https?:\/\/\{host\}(?=[:/]|$)/.test(pattern) ? '' : pattern,
  ];
  return [...new Set(all.filter(Boolean).map(hostOf))];
}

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
    oauthTokenUrl: address(oauth.tokenUrl),
    oauthClientId: text(oauth.clientId),
    oauthScope: text(oauth.scope),
    clientId: text(c.clientId),
    registryKind: c.registryKind === 'confluent' || address(c.registryUrl) ? 'confluent' : 'none',
    registryUrl: address(c.registryUrl),
    connectUrl: address(c.connectUrl),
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
      openwireUrl: address(n.openwireUrl),
      jolokiaUrl: address(n.jolokiaUrl),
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
  const [first = '', ...more] = addresses(c.seedUrls);
  return {
    ...ARTEMIS_EMPTY,
    ...identity(search),
    seed: first,
    moreSeeds: more.map((url) => newSeedRow(url)),
    username: text(object(c.credentials).username),
    coreUsername: text(object(c.coreCredentials).username),
    pattern: address(c.managementUrlPattern),
  };
}
