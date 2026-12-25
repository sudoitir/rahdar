import type { IdentityValues } from '../registration/types.ts';
import type { PluginClusterDetail, PluginClusterField, PluginClusterKind } from './api.ts';

export type FieldValue = string | number | boolean;

/** What the form of a kind of cluster holds. A stored secret is never in it. */
export interface KindValues extends IdentityValues {
  authType: string;
  certificate: string;
  /** By {@link fieldKey}. */
  fields: Record<string, FieldValue>;
  /** The stored secrets the operator wants gone, by {@link fieldKey}. */
  dropped: Record<string, boolean>;
}

/** Which secrets the server has. `lost` when it has some and cannot open them, so that which ones is not known. */
export interface StoredSecrets {
  names: readonly string[];
  lost: boolean;
}

export const NOTHING_STORED: StoredSecrets = { names: [], lost: false };

/** The connection as the API takes it, for a new cluster and for a changed one. */
export interface KindConnection {
  authType: string;
  config: Record<string, FieldValue>;
  secrets: Record<string, string>;
  certificate: string;
}

/** A name such as `auth.username` as one key: the form reads a dot as a step into an object. */
export const fieldKey = (name: string) => name.replaceAll('.', ':');
export const fieldPath = (name: string) => `fields.${fieldKey(name)}`;

export const SIGN_IN: Record<string, string> = {
  none: 'None',
  basic: 'User name and password',
  bearer: 'Token',
  'api-key': 'API key',
  'oauth2-client-credentials': 'OAuth client credentials',
  'client-certificate': 'Client certificate',
};

/** The fields of the sign-ins, which are not the plugin's, for when the plugin does not run and no kind is there to name them. */
export const SIGN_IN_FIELDS: Record<string, string> = {
  'auth.username': 'User name',
  'auth.password': 'Password',
  'auth.token': 'Token',
  'auth.header': 'Header',
  'auth.key': 'Key',
  'auth.tokenUrl': 'Token address',
  'auth.clientId': 'Client ID',
  'auth.clientSecret': 'Client secret',
  'auth.scope': 'Scope',
  'auth.tokenCertificate': 'Certificate of the token address',
};

const UNITS: Record<string, (n: string) => string> = {
  s: (n) => `PT${n}S`,
  m: (n) => `PT${n}M`,
  h: (n) => `PT${n}H`,
  d: (n) => `P${n}D`,
};

/** `30s` as the server keeps it, `PT30S`; anything else as it was typed, for the server to judge. */
export function durationOf(typed: string): string {
  const short = /^(\d+) ?([smhd])$/.exec(typed.trim());
  return short ? UNITS[short[2]](short[1]) : typed.trim();
}

/** The other way, for a stored value of one unit. */
export function durationWords(kept: string): string {
  const time = /^PT(\d+)([SMH])$/.exec(kept) ?? /^P(\d+)(D)$/.exec(kept);
  return time ? `${time[1]}${time[2].toLowerCase()}` : kept;
}

const signInFields = (kind: PluginClusterKind, authType: string): PluginClusterField[] =>
  kind.auth.find((auth) => auth.type === authType)?.fields ?? [];

const emptyOf = (field: PluginClusterField): FieldValue => {
  const given = field.defaultValue as FieldValue | null | undefined;
  if (given === null || given === undefined) return field.type === 'boolean' ? false : '';
  return field.type === 'duration' ? durationWords(String(given)) : given;
};

/** The form as it opens: the fields' own defaults, over them what is stored. */
export function valuesOf(kind: PluginClusterKind, detail?: PluginClusterDetail): KindValues {
  const fields: Record<string, FieldValue> = {};
  for (const field of [...kind.auth.flatMap((auth) => auth.fields), ...kind.fields]) {
    const stored = field.secret ? undefined : (detail?.config[field.name] as FieldValue | undefined);
    if (stored === undefined) {
      // A default that was not saved is not what the cluster has.
      fields[fieldKey(field.name)] = detail && field.type !== 'boolean' ? '' : emptyOf(field);
    } else {
      fields[fieldKey(field.name)] = field.type === 'duration' ? durationWords(String(stored)) : stored;
    }
  }
  return {
    name: detail?.summary.name ?? '',
    description: detail?.summary.description ?? '',
    environmentId: detail?.summary.environmentId ?? '',
    authType: detail?.authType ?? kind.auth[0]?.type ?? 'none',
    certificate: detail?.certificate ?? '',
    fields,
    dropped: {},
  };
}

/** The fields on screen: those of the chosen sign-in and the kind's own, without the ones another value hides. */
export function shownFields(kind: PluginClusterKind, values: KindValues) {
  const seen = new Map<string, FieldValue>();
  const shown = (field: PluginClusterField) => {
    const when = field.showWhen;
    if (when && seen.get(when.field) !== when.value) return false;
    seen.set(field.name, values.fields[fieldKey(field.name)] ?? emptyOf(field));
    return true;
  };
  return { signIn: signInFields(kind, values.authType).filter(shown), own: kind.fields.filter(shown) };
}

const blank = (value: FieldValue | undefined) => value === undefined || (typeof value === 'string' && !value.trim());

function problemOf(field: PluginClusterField, value: FieldValue | undefined, stored: StoredSecrets): string | null {
  if (blank(value)) {
    const kept = field.secret && stored.names.includes(field.name);
    return field.required && !kept ? `Enter the ${field.label.toLowerCase()}.` : null;
  }
  const text = String(value).trim();
  switch (field.type) {
    case 'url':
      return /^[a-z][a-z0-9+.-]*:\/\/[^\s/]+/i.test(text)
        ? null
        : 'Enter a whole address, such as https://service.example.com.';
    case 'number':
      return Number.isFinite(Number(text)) ? null : 'Enter a number.';
    case 'duration':
      return /^(\d+ ?[smhd]|P.+)$/.test(text) ? null : 'Enter a time, such as 30s or 5m.';
    case 'json':
      try {
        JSON.parse(text);
        return null;
      } catch {
        return 'This is not valid JSON.';
      }
    default:
      return null;
  }
}

/** What the operator can put right before asking the server, by the path of each field. */
export function problemsOf(kind: PluginClusterKind, values: KindValues, stored: StoredSecrets): Record<string, string> {
  const problems: Record<string, string> = {};
  if (!values.name.trim()) problems.name = 'Enter a name.';
  if (values.authType === 'client-certificate' && !values.certificate.trim()) {
    problems.certificate = 'Choose the certificate to sign in with.';
  }
  const { signIn, own } = shownFields(kind, values);
  for (const field of [...signIn, ...own]) {
    const problem = problemOf(field, values.fields[fieldKey(field.name)], stored);
    if (problem) problems[fieldPath(field.name)] = problem;
  }
  return problems;
}

/** What is sent: only what is on screen, and a stored secret that was left alone is not named, so that it stays. */
export function connectionOf(kind: PluginClusterKind, values: KindValues, stored: StoredSecrets): KindConnection {
  const config: Record<string, FieldValue> = {};
  const secrets: Record<string, string> = {};
  const { signIn, own } = shownFields(kind, values);
  for (const field of [...signIn, ...own]) {
    const key = fieldKey(field.name);
    const value = values.fields[key];
    if (field.secret) {
      if (!blank(value)) secrets[field.name] = String(value);
      else if (values.dropped[key] || (stored.lost && !field.required)) secrets[field.name] = '';
    } else if (!blank(value)) {
      if (field.type === 'number') config[field.name] = Number(value);
      else if (field.type === 'duration') config[field.name] = durationOf(String(value));
      else config[field.name] = value;
    }
  }
  return { authType: values.authType, config, secrets, certificate: kind.tls ? values.certificate.trim() : '' };
}

/** Where the form shows what the server says of a field, or null when it does not show that field. */
export function pathOf(kind: PluginClusterKind, values: KindValues, field: string): string | null {
  if (['name', 'description', 'environmentId', 'authType', 'certificate'].includes(field)) return field;
  const name = field.replace(/^(config|secrets)\./, '');
  const { signIn, own } = shownFields(kind, values);
  return [...signIn, ...own].some((candidate) => candidate.name === name) ? fieldPath(name) : null;
}
