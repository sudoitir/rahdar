import { pairProblems } from '../../ui/formPairs.ts';
import type { KafkaConnection, SaslMechanism, SecurityProtocol } from './api.ts';
import { parseBootstrapServers } from './bootstrapServers.ts';

/** How an OAUTHBEARER account gets its token: it signs in for one, or it was given one. */
export type OauthSource = 'client' | 'token';

export const OAUTH_SOURCES: { value: OauthSource; label: string }[] = [
  { value: 'client', label: 'Client id and secret' },
  { value: 'token', label: 'A token' },
];

/** What the Kafka connection form holds. */
export interface KafkaFields {
  bootstrap: string;
  securityProtocol: SecurityProtocol;
  saslMechanism: SaslMechanism | '';
  username: string;
  password: string;
  token: string;
  oauthSource: OauthSource;
  oauthTokenUrl: string;
  oauthClientId: string;
  oauthClientSecret: string;
  oauthScope: string;
  /** One `name=value` per line. */
  oauthExtensions: string;
  tlsBundle: string;
  clientId: string;
  registryKind: 'none' | 'confluent';
  registryUrl: string;
  registryCredentials: string;
  /** Whether a registry credential is already stored. Not sent. */
  registrySecretStored: boolean;
  connectUrl: string;
  connectCredentials: string;
  /** Whether a Kafka Connect credential is already stored. Not sent. */
  connectSecretStored: boolean;
  /** Whether the cluster already has a Connect endpoint: emptying the URL then clears it. Not sent. */
  connectStored: boolean;
}

export const KAFKA_EMPTY: KafkaFields = {
  bootstrap: '',
  securityProtocol: 'PLAINTEXT',
  saslMechanism: '',
  username: '',
  password: '',
  token: '',
  oauthSource: 'client',
  oauthTokenUrl: '',
  oauthClientId: '',
  oauthClientSecret: '',
  oauthScope: '',
  oauthExtensions: '',
  tlsBundle: '',
  clientId: '',
  registryKind: 'none',
  registryUrl: '',
  registryCredentials: '',
  registrySecretStored: false,
  connectUrl: '',
  connectCredentials: '',
  connectSecretStored: false,
  connectStored: false,
};

export const KAFKA_PAIRS: [string, string][] = [
  ['username', 'password'],
  ['registryKind', 'registryUrl'],
  ['connectUrl', 'connectCredentials'],
];

export const PROTOCOLS: { value: SecurityProtocol; label: string }[] = [
  { value: 'PLAINTEXT', label: 'Plaintext (no encryption, no authentication)' },
  { value: 'SSL', label: 'TLS' },
  { value: 'SASL_PLAINTEXT', label: 'SASL over plaintext' },
  { value: 'SASL_SSL', label: 'SASL over TLS' },
];

export const MECHANISMS: SaslMechanism[] = ['PLAIN', 'SCRAM-SHA-256', 'SCRAM-SHA-512', 'OAUTHBEARER'];

export const usesSasl = (protocol: SecurityProtocol): boolean => protocol.startsWith('SASL_');
export const usesTls = (protocol: SecurityProtocol): boolean => protocol === 'SSL' || protocol === 'SASL_SSL';

/** What the brokers are sent beside the token, and what is wrong with the lines typed. */
export function extensionsOf(text: string): { extensions: Record<string, string>; problem: string | null } {
  const extensions: Record<string, string> = {};
  let problem: string | null = null;
  for (const line of text.split('\n').map((l) => l.trim())) {
    if (!line) continue;
    const at = line.indexOf('=');
    const name = line.slice(0, at).trim();
    const value = line.slice(at + 1).trim();
    if (at < 1 || !value) problem ??= 'Enter each extension as name=value, one per line.';
    else if (!/^[A-Za-z]{1,64}$/.test(name) || name === 'auth')
      problem ??= `“${name}” is not a valid name: use letters only, and not “auth”.`;
    else if (!/^[\x20-\x7E]{1,256}$/.test(value))
      problem ??= `The value of ${name} has characters that cannot be sent.`;
    else if (Object.hasOwn(extensions, name)) problem ??= `${name} is there twice.`;
    else extensions[name] = value;
  }
  return { extensions, problem };
}

const extensionLines = (extensions?: Record<string, string> | null): string =>
  Object.entries(extensions ?? {})
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([name, value]) => `${name}=${value}`)
    .join('\n');

/** The addresses typed, each with `host:port`, and what is wrong with them by field. */
export function bootstrapOf(values: KafkaFields): { servers: string[]; problem: string | null } {
  const entries = parseBootstrapServers(values.bootstrap);
  const servers = entries.flatMap((e) => (e.address ? [e.address] : []));
  const bad = entries.find((e) => e.problem);
  if (bad) return { servers, problem: bad.problem };
  return { servers, problem: servers.length === 0 ? 'Add at least one bootstrap server, as host:port.' : null };
}

/**
 * Whether the stored secret must be entered again: the connection now goes somewhere new or as someone
 * else, and a stored secret is never sent there. Always true for a registration, which stores none.
 */
export function secretRequired(values: KafkaFields, stored: KafkaConnection | null): boolean {
  if (!stored) return true;
  const known = new Set(stored.bootstrapServers);
  const username = stored.credentials && 'username' in stored.credentials ? stored.credentials.username : '';
  const oauth = stored.credentials?.oauth;
  if (values.saslMechanism === 'OAUTHBEARER' && values.oauthSource !== (oauth ? 'client' : 'token')) return true;
  if (
    values.saslMechanism === 'OAUTHBEARER' &&
    oauth &&
    (values.oauthTokenUrl.trim() !== oauth.tokenUrl || values.oauthClientId.trim() !== oauth.clientId)
  )
    return true;
  return (
    bootstrapOf(values).servers.some((s) => !known.has(s)) ||
    values.securityProtocol !== stored.securityProtocol ||
    values.saslMechanism !== (stored.saslMechanism ?? '') ||
    values.username !== (username ?? '')
  );
}

/** What is wrong with the values as they stand, by field; the form can be sent only when this is empty. */
export function kafkaProblems(values: KafkaFields, stored: KafkaConnection | null = null): Record<string, string> {
  const problems: Record<string, string> = { ...registryProblems(values, stored), ...connectProblems(values, stored) };
  const { problem } = bootstrapOf(values);
  if (problem) problems.bootstrap = problem;
  if (!usesSasl(values.securityProtocol)) return problems;
  if (!values.saslMechanism) {
    problems.saslMechanism = 'Choose the SASL mechanism the brokers use.';
    return problems;
  }
  const again = secretRequired(values, stored);
  if (values.saslMechanism === 'OAUTHBEARER' && values.oauthSource === 'client') {
    if (!/^https?:\/\/\S+$/i.test(values.oauthTokenUrl.trim()))
      problems.oauthTokenUrl = 'Enter the token endpoint, as an http or https URL.';
    if (!values.oauthClientId.trim()) problems.oauthClientId = 'Enter the client id.';
    const beside = extensionsOf(values.oauthExtensions).problem;
    if (beside) problems.oauthExtensions = beside;
    if (again && !values.oauthClientSecret.trim())
      problems.oauthClientSecret = stored
        ? 'Enter the client secret again: the connection changed.'
        : 'Enter the client secret.';
    return problems;
  }
  if (values.saslMechanism === 'OAUTHBEARER') {
    if (again && !values.token) problems.token = 'Enter the token.';
    return problems;
  }
  Object.assign(
    problems,
    stored
      ? {}
      : pairProblems(
          {
            name: 'username',
            value: values.username,
            missing: 'Enter the username for this password, or clear the password.',
          },
          {
            name: 'password',
            value: values.password,
            missing: 'Enter the password for this username, or clear the username.',
          },
        ),
  );
  if (!values.username) problems.username ??= 'Enter the username.';
  else if (again && !values.password) problems.password ??= 'Enter the password again: the connection changed.';
  return problems;
}

/**
 * The connection these values describe, ready to check or save. Optional fields are left out rather than sent as
 * null: Jackson reads both as null, a mechanism is cleared when the protocol is sent without one, and an absent
 * bundle or client id keeps the stored value (an empty string is what clears those).
 */
export function kafkaConnection(values: KafkaFields): KafkaConnection {
  const sasl = usesSasl(values.securityProtocol);
  let credentials: KafkaConnection['credentials'];
  const { extensions } = extensionsOf(values.oauthExtensions);
  if (sasl && values.saslMechanism === 'OAUTHBEARER' && values.oauthSource === 'client')
    credentials = {
      oauth: {
        tokenUrl: values.oauthTokenUrl.trim(),
        clientId: values.oauthClientId.trim(),
        ...(values.oauthClientSecret.trim() ? { clientSecret: values.oauthClientSecret } : {}),
        ...(values.oauthScope.trim() ? { scope: values.oauthScope.trim() } : {}),
        ...(Object.keys(extensions).length > 0 ? { extensions } : {}),
      },
    };
  else if (sasl && values.saslMechanism === 'OAUTHBEARER')
    credentials = values.token ? { token: values.token } : undefined;
  else if (sasl) credentials = { username: values.username, password: values.password || undefined };
  return {
    system: 'kafka',
    bootstrapServers: bootstrapOf(values).servers,
    securityProtocol: values.securityProtocol,
    ...(sasl && values.saslMechanism ? { saslMechanism: values.saslMechanism } : {}),
    ...(credentials ? { credentials } : {}),
    ...(usesTls(values.securityProtocol) && values.tlsBundle ? { tlsBundle: values.tlsBundle } : {}),
    ...(values.clientId ? { clientId: values.clientId } : {}),
    registryKind: values.registryKind,
    ...(values.registryKind === 'confluent' && values.registryUrl.trim()
      ? { registryUrl: values.registryUrl.trim() }
      : {}),
    ...(values.registryCredentials.trim() ? { registryCredentials: values.registryCredentials } : {}),
    ...connectFields(values),
  };
}

/**
 * The Connect endpoint as the request carries it: a URL, an empty string that clears a stored one, or nothing. An empty
 * credential keeps the stored one.
 */
function connectFields(values: KafkaFields): Pick<KafkaConnection, 'connectUrl' | 'connectCredentials'> {
  const url = values.connectUrl.trim();
  let connectUrl: { connectUrl: string } | undefined;
  if (url) connectUrl = { connectUrl: url };
  else if (values.connectStored) connectUrl = { connectUrl: '' };
  return {
    ...connectUrl,
    ...(url && values.connectCredentials.trim() ? { connectCredentials: values.connectCredentials } : {}),
  };
}

/** The Connect URL is optional, but an entered one is an http or https URL, and a changed one never reuses a stored credential. */
function connectProblems(values: KafkaFields, stored: KafkaConnection | null): Record<string, string> {
  const problems: Record<string, string> = {};
  const url = values.connectUrl.trim();
  if (!url) {
    if (values.connectCredentials.trim())
      problems.connectUrl = 'Enter the Connect URL for this credential, or clear the credential.';
    return problems;
  }
  if (!/^https?:\/\//i.test(url)) problems.connectUrl = 'The Connect URL must be an http or https URL.';
  else if (!values.connectCredentials.trim()) {
    problems.connectCredentials = connectSecretMissing(values, stored, url);
    if (!problems.connectCredentials) delete problems.connectCredentials;
  }
  return problems;
}

function connectSecretMissing(values: KafkaFields, stored: KafkaConnection | null, url: string): string {
  const changed = Boolean(stored) && url !== (stored?.connectUrl ?? '');
  if (changed && values.connectSecretStored) {
    return 'Enter the Connect credential again: the stored one is never sent to an endpoint the cluster did not already use.';
  }
  return '';
}

/** Kind and URL go together. A changed registry never reuses a stored credential. */
function registryProblems(values: KafkaFields, stored: KafkaConnection | null): Record<string, string> {
  const problems: Record<string, string> = {};
  const url = values.registryUrl.trim();
  if (values.registryKind === 'confluent') {
    if (!url) problems.registryUrl = 'Enter the registry URL, or set the registry kind to none.';
    else if (!/^https?:\/\//i.test(url)) problems.registryUrl = 'registryUrl must be an http or https URL.';
  } else if (url) {
    problems.registryKind = 'Set the registry kind to Confluent-compatible, or clear the URL.';
  }
  const storedKind = stored?.registryKind ?? 'none';
  const storedUrl = stored?.registryUrl ?? '';
  const changed = Boolean(stored) && (values.registryKind !== storedKind || url !== storedUrl);
  if (
    changed &&
    values.registrySecretStored &&
    values.registryKind === 'confluent' &&
    !values.registryCredentials.trim()
  ) {
    problems.registryCredentials =
      'Enter the registry credential again: the stored one is never sent to a registry the cluster did not already use.';
  }
  return problems;
}

/** The form's starting values for a stored connection: never a secret. */
export function kafkaFieldsOf(
  stored: KafkaConnection,
  registrySecretStored = false,
  connectSecretStored = false,
): KafkaFields {
  const username = stored.credentials && 'username' in stored.credentials ? stored.credentials.username : '';
  return {
    bootstrap: stored.bootstrapServers.join('\n'),
    securityProtocol: stored.securityProtocol as SecurityProtocol,
    saslMechanism: (stored.saslMechanism ?? '') as SaslMechanism | '',
    username: username ?? '',
    password: '',
    token: '',
    oauthSource: stored.saslMechanism === 'OAUTHBEARER' && !stored.credentials?.oauth ? 'token' : 'client',
    oauthTokenUrl: stored.credentials?.oauth?.tokenUrl ?? '',
    oauthClientId: stored.credentials?.oauth?.clientId ?? '',
    oauthClientSecret: '',
    oauthScope: stored.credentials?.oauth?.scope ?? '',
    oauthExtensions: extensionLines(stored.credentials?.oauth?.extensions),
    tlsBundle: stored.tlsBundle ?? '',
    clientId: stored.clientId ?? '',
    registryKind: stored.registryKind ?? 'none',
    registryUrl: stored.registryUrl ?? '',
    registryCredentials: '',
    registrySecretStored,
    connectUrl: stored.connectUrl ?? '',
    connectCredentials: '',
    connectSecretStored,
    connectStored: Boolean(stored.connectUrl),
  };
}

/** A stored connection as the cluster view reads it back: the account's name, never a secret. */
export function storedKafka(detail: {
  bootstrapServers: string[];
  securityProtocol: string;
  saslMechanism?: string | null;
  username?: string | null;
  tlsBundle?: string | null;
  clientId?: string | null;
  registryKind?: 'none' | 'confluent';
  registryUrl?: string | null;
  connectUrl?: string | null;
  oauthTokenUrl?: string | null;
  oauthScope?: string | null;
  oauthExtensions?: Record<string, string> | null;
}): KafkaConnection {
  let credentials: KafkaConnection['credentials'];
  if (detail.oauthTokenUrl)
    credentials = {
      oauth: {
        tokenUrl: detail.oauthTokenUrl,
        clientId: detail.username ?? '',
        ...(detail.oauthScope ? { scope: detail.oauthScope } : {}),
        ...(detail.oauthExtensions ? { extensions: detail.oauthExtensions } : {}),
      },
    };
  else if (detail.username) credentials = { username: detail.username };
  return {
    system: 'kafka',
    bootstrapServers: detail.bootstrapServers,
    securityProtocol: detail.securityProtocol,
    ...(detail.saslMechanism ? { saslMechanism: detail.saslMechanism } : {}),
    ...(credentials ? { credentials } : {}),
    ...(detail.tlsBundle ? { tlsBundle: detail.tlsBundle } : {}),
    ...(detail.clientId ? { clientId: detail.clientId } : {}),
    ...(detail.registryKind ? { registryKind: detail.registryKind } : {}),
    ...(detail.registryUrl ? { registryUrl: detail.registryUrl } : {}),
    ...(detail.connectUrl ? { connectUrl: detail.connectUrl } : {}),
  };
}
