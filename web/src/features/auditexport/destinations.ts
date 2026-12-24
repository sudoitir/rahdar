import { branding } from '../../branding.ts';
import { absoluteLabel, elapsedLabel } from '../../kernel/time/time.ts';
import { formatNumber } from '../../ui/number.ts';
import type { Destination, DestinationRequest, Kind } from './destinationsApi.ts';

/** The kinds in the order they are offered, by the names people know them by. */
export const KINDS: Readonly<Record<Kind, string>> = {
  SYSLOG: 'Syslog over TLS',
  WEBHOOK: 'Webhook',
  SPLUNK_HEC: 'Splunk',
  ELASTIC: 'Elasticsearch',
};
export const KIND_ORDER = Object.keys(KINDS) as Kind[];
export const kindOf = (value: unknown): Kind | undefined => KIND_ORDER.find((kind) => kind === value);

/** What the server gives the events of a new Splunk destination when nothing else is asked for. */
export const SOURCE_TYPE = `${branding.productName.toLowerCase()}:audit`;

/** The search in Splunk for what arrived with this source type. */
export const splunkSearch = (sourceType: string | null | undefined) =>
  `sourcetype="${sourceType?.trim() || SOURCE_TYPE}"`;

/** The address without what is kept secret of it. */
export const addressOf = ({ settings }: Pick<Destination, 'settings'>): string =>
  settings.url ? settings.url.replace(/^https:\/\//, '') : `${settings.host}:${settings.port}`;

export const entries = (count: number) => `${formatNumber(count)} ${count === 1 ? 'entry' : 'entries'}`;

/** Records reach a destination within seconds, so one that waits longer than this is late. */
const LATE_MS = 5 * 60_000;

/**
 * How a destination stands. `late`: entries wait and nothing fails. `chain`: records wait for their entry, which is
 * nothing the destination can help.
 */
export type State = 'current' | 'new' | 'late' | 'chain' | 'failing' | 'refused' | 'paused';

export function stateOf({ enabled, delivery }: Destination, now: number): State {
  if (!enabled) return 'paused';
  if (delivery.refusedEntry != null) return 'refused';
  if (delivery.failures > 0) return 'failing';
  if (delivery.waitingSince && now - Date.parse(delivery.waitingSince) > LATE_MS) {
    return delivery.waitingEntries > 0 ? 'late' : 'chain';
  }
  return delivery.deliveredAt ? 'current' : 'new';
}

const STATE_WORDS: Readonly<Record<State, string>> = {
  current: 'Up to date',
  new: 'Ready for the first record',
  late: 'Catching up',
  chain: 'Waiting for the audit chain',
  failing: 'Not delivering',
  refused: 'Stopped',
  paused: 'Paused',
};

export function stateWords(destination: Destination, now: number): string {
  return STATE_WORDS[stateOf(destination, now)];
}

/** Whether records wait that somebody has to do something about, or may be lost. */
export const isBehind = (state: State) => state !== 'current' && state !== 'new';

export type Reason = 'ADDRESS' | 'CERTIFICATE' | 'CONNECTION' | 'REFUSED' | 'TIMEOUT' | 'FAILED';

export interface Cause {
  reason: Reason;
  /** In the server's words: never what the receiver said. */
  message: string;
  /** Whether the receiver blames what is in the entry. Undefined when that is not said, as after a test. */
  content?: boolean;
}

const REASONS: readonly Reason[] = ['ADDRESS', 'CERTIFICATE', 'CONNECTION', 'REFUSED', 'TIMEOUT', 'FAILED'];
const reasonOf = (value: string | null | undefined): Reason => REASONS.find((reason) => reason === value) ?? 'FAILED';

/**
 * Takes a stored error apart: `REFUSED entry 12: The receiver answered 400.` blames the entry, and `REFUSED at entry 12: The
 * receiver answered 401.` says only how far it got.
 */
export function causeOf(lastError: string | null | undefined): Cause | undefined {
  if (!lastError) return undefined;
  const [, reason, message] = /^([A-Z]+)(?: [^:]*)?: (.*)$/s.exec(lastError) ?? [];
  const content = reason === 'REFUSED' ? !lastError.startsWith('REFUSED at ') : undefined;
  return { reason: reasonOf(reason), message: message ?? lastError, content };
}

export const causeOfTest = (reason: string | null | undefined, message: string | null | undefined): Cause => ({
  reason: reasonOf(reason),
  message: message ?? '',
});

/** What went wrong, in one sentence for somebody who does not know the reason's name. */
export function causeText({ reason, message, content }: Cause): string {
  if (reason === 'FAILED') return 'Something went wrong on this server.';
  // An answer about one entry reads as if that entry were the trouble, also when the credentials or the index are.
  return content ? message : message.replace(/^An entry was refused with status (\d+)\.$/, 'The receiver answered $1.');
}

const TRIED_AGAIN = 'What waits is sent again by itself.';

function refusedAdvice(kind: Kind, status: number, index: string | null | undefined, content?: boolean): string {
  if (status === 401 || status === 403) {
    if (kind === 'SPLUNK_HEC') return 'The token is wrong or disabled, or may not write to its index.';
    if (kind === 'ELASTIC') return `The credentials are wrong, or may not create documents in ${index}.`;
    return 'Check the path of the address, and that the receiver has the same signing key.';
  }
  if (status === 404) {
    if (kind === 'WEBHOOK') return 'Check the path of the address.';
    if (kind === 'ELASTIC') return `Check the address, and that ${index} exists or may be created.`;
    return 'Enter the address of the server alone, without the path of the API.';
  }
  if (status === 413) return 'Let the receiver accept larger requests.';
  if (status === 429) return `The receiver has too much to do. ${TRIED_AGAIN}`;
  if (status >= 500) return `The receiver has a problem of its own. ${TRIED_AGAIN}`;
  if (status >= 300 && status < 400) return 'Enter the address it redirects to.';
  if (kind === 'SPLUNK_HEC' && !content)
    return 'Turn indexer acknowledgment off for the token, and check that its index exists.';
  if (kind === 'ELASTIC' && (content === false || (status !== 400 && status !== 422))) {
    return `Check the address, and that ${index} is a valid name and open for writing.`;
  }
  if (kind === 'ELASTIC') {
    return `The mapping of ${index} may not fit. Create the index template that Edit shows, then replace the index by a new one: one that exists keeps its mapping.`;
  }
  return 'Look in the log of the receiver for why it refuses.';
}

/** What to do about it, for this kind of tool. */
export function adviceFor(
  { kind, settings }: Pick<Destination, 'kind' | 'settings'>,
  { reason, message, content }: Cause,
): string {
  const host = settings.host ?? hostOf(settings.url);
  switch (reason) {
    case 'ADDRESS':
      return 'Loopback, link-local and multicast addresses are not allowed. Enter the address the receiver has in the network.';
    case 'CERTIFICATE':
      return `The certificate has to name ${host}. If a private authority signed it, add that authority's certificate.`;
    case 'CONNECTION':
      return 'Check the host and the port, and that a firewall lets this server through. A proxy is not used.';
    case 'TIMEOUT':
      return 'Check that the receiver runs, and that no firewall drops the connection.';
    case 'REFUSED':
      return refusedAdvice(kind, Number(/\b[1-5]\d\d\b/.exec(message)?.[0] ?? 0), settings.index, content);
    default:
      return 'The log of this server names the cause.';
  }
}

/** How much of the time a waiting record is kept has passed, from 0 to 1. Undefined when nothing is lost or waits. */
export function usedUp({ delivery }: Destination, now: number): number | undefined {
  if (!delivery.waitingSince || !delivery.keptUntil) return undefined;
  const from = Date.parse(delivery.waitingSince);
  const until = Date.parse(delivery.keptUntil);
  return until <= from ? 1 : Math.min(1, Math.max(0, (now - from) / (until - from)));
}

/** From when on records are lost for the destination if nothing changes. */
export function lossText({ delivery }: Destination, now: number): string {
  if (!delivery.waitingSince) return 'Nothing waits.';
  if (!delivery.keptUntil) return 'Nothing is lost: entries are kept for ever.';
  const left = Date.parse(delivery.keptUntil) - now;
  if (left <= 0) return 'Records are being lost for it now.';
  return `Lost in ${elapsedLabel(left)}`;
}

/** The destinations in one sentence: whether all is well, and else how many are not and when the first record is lost. */
export function leadOf(destinations: readonly Destination[], now: number): { text: string; more?: string } {
  const behind = destinations.filter((destination) => isBehind(stateOf(destination, now)));
  const all = destinations.length;
  if (behind.length === 0) {
    if (all === 1) return { text: 'The destination is up to date.' };
    return { text: `All ${formatNumber(all)} destinations are up to date.` };
  }
  const text =
    all === 1
      ? 'The destination is not up to date.'
      : `${formatNumber(behind.length)} of ${formatNumber(all)} destinations ${behind.length === 1 ? 'is' : 'are'} not up to date.`;
  const first = behind
    .flatMap(({ delivery }) => (delivery.waitingSince && delivery.keptUntil ? [Date.parse(delivery.keptUntil)] : []))
    .sort((a, b) => a - b)[0];
  if (first === undefined) return { text };
  return {
    text,
    more: first <= now ? 'Records are being lost now.' : `The first record is lost at ${absoluteLabel(first)}.`,
  };
}

/** The worst first, so nobody has to look for it. */
const WEIGHT: Readonly<Record<State, number>> = {
  refused: 0,
  failing: 0,
  paused: 1,
  late: 2,
  chain: 2,
  new: 3,
  current: 3,
};
export const worstFirst = (destinations: readonly Destination[], now: number): Destination[] =>
  [...destinations].sort(
    (a, b) =>
      WEIGHT[stateOf(a, now)] - WEIGHT[stateOf(b, now)] || a.name.localeCompare(b.name, undefined, { numeric: true }),
  );

// ---- the form --------------------------------------------------------------------------------------

export interface Values {
  name: string;
  url: string;
  host: string;
  port: string;
  facility: string;
  structuredDataId: string;
  hostname: string;
  index: string;
  signIn: 'apiKey' | 'password';
  username: string;
  sourceType: string;
  secret: string;
  caPem: string;
}
export type Field = keyof Values;

/** The fields of each kind, in the order they stand. */
export const FIELDS: Readonly<Record<Kind, readonly Field[]>> = {
  SYSLOG: ['name', 'host', 'port', 'caPem', 'facility', 'structuredDataId', 'hostname'],
  WEBHOOK: ['name', 'url', 'secret', 'caPem'],
  SPLUNK_HEC: ['name', 'url', 'secret', 'caPem', 'sourceType'],
  ELASTIC: ['name', 'url', 'index', 'username', 'secret', 'caPem'],
};

export const valuesOf = (stored?: Destination): Values => ({
  name: stored?.name ?? '',
  url: stored?.settings.url ?? '',
  host: stored?.settings.host ?? '',
  port: String(stored?.settings.port ?? 6514),
  facility: stored?.settings.facility == null ? '' : String(stored.settings.facility),
  structuredDataId: stored?.settings.structuredDataId ?? '',
  hostname: stored?.settings.hostname ?? '',
  index: stored?.settings.index ?? '',
  signIn: stored?.secretsSet.includes('password') ? 'password' : 'apiKey',
  username: stored?.settings.username ?? '',
  sourceType: stored?.settings.sourceType ?? '',
  secret: '',
  caPem: stored?.settings.caPem ?? '',
});

function parsed(url: string | null | undefined): URL | undefined {
  return url && URL.canParse(url.trim()) ? new URL(url.trim()) : undefined;
}
const hostOf = (url: string | null | undefined) => parsed(url)?.hostname ?? 'the host';
/** What follows the host and port as it was typed; the parser would add a slash. */
const pathOf = (url: string) => url.trim().replace(/^https:\/\/[^/?#]*/i, '');

const target = (kind: Kind, { host, port, url }: { host?: string | null; port?: unknown; url?: string | null }) =>
  kind === 'SYSLOG' ? `${(host ?? '').trim().toLowerCase()}:${port}` : parsed(url)?.host;
/** The certificates alone, however their lines are broken: the server keeps nothing else of the text. */
const certificates = (pem: string | null | undefined) =>
  [...(pem ?? '').matchAll(/-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----/gs)]
    .map(([, body]) => body!.replaceAll(/\s/g, ''))
    .join('\n');

/** Whether a path is entered, or the stored one removed. The stored path is not known here, so any counts as another. */
function changesPath(stored: Destination, url: string): boolean {
  const path = pathOf(url);
  return path !== '' && (path !== '/' || stored.hasPath);
}

/** Whether what is sent might be read by somebody else than before, so that what is stored has to be entered again. */
export function movesAway(stored: Destination, values: Values): boolean {
  return (
    target(stored.kind, stored.settings) !== target(stored.kind, values) ||
    changesPath(stored, values.url) ||
    certificates(stored.settings.caPem) !== certificates(values.caPem)
  );
}

export const secretName = (kind: Kind, { signIn }: Pick<Values, 'signIn'>): string | undefined =>
  ({ SYSLOG: undefined, WEBHOOK: 'signingKey', SPLUNK_HEC: 'token', ELASTIC: signIn })[kind];

/** Whether the secret has to be typed: there is none yet, or the stored one is not used any more. */
export function needsSecret(kind: Kind, values: Values, stored?: Destination): boolean {
  const name = secretName(kind, values);
  if (!name) return false;
  return !stored || !stored.secretsSet.includes(name) || movesAway(stored, values);
}

function urlProblem(kind: Kind, values: Values, stored?: Destination): string | null {
  const url = parsed(values.url);
  if (!url || url.protocol !== 'https:') return 'Enter an address that begins with https://';
  if (url.username || url.password) return 'Leave user name and password out of the address.';
  if (url.hash) return 'Leave out the part from # on.';
  if (kind !== 'WEBHOOK' && url.search) return 'Leave out the part from ? on.';
  if (stored?.hasPath && movesAway(stored, values) && pathOf(values.url) === '') {
    return 'Enter the whole address with its path, or end it with / for none.';
  }
  return null;
}

const NEEDED: Readonly<Record<string, string>> = {
  signingKey: 'Enter the signing key, or generate one.',
  token: 'Enter the token.',
  apiKey: 'Enter the API key.',
  password: 'Enter the password.',
};

const wholeNumber = (text: string, from: number, to: number) =>
  /^\d+$/.test(text.trim()) && Number(text) >= from && Number(text) <= to;

/** What is wrong with a field, or null. */
export function problemOf(kind: Kind, field: Field, values: Values, stored?: Destination): string | null {
  const text = values[field].trim();
  switch (field) {
    case 'name':
      return text ? null : 'Enter a name.';
    case 'url':
      return urlProblem(kind, values, stored);
    case 'host':
      return /^[A-Za-z0-9._:-]+$/.test(text) ? null : 'Enter a host name or an IP address.';
    case 'port':
      return wholeNumber(text, 1, 65_535) ? null : 'Enter a port from 1 to 65535.';
    case 'facility':
      return text === '' || wholeNumber(text, 0, 23) ? null : 'Enter a number from 0 to 23.';
    case 'structuredDataId':
      return /^[^\s=\]"]{0,32}$/.test(text) ? null : 'Use up to 32 characters, without spaces, =, ] and quotes.';
    case 'index':
      return text ? null : 'Enter the index or data stream.';
    case 'username':
      if (values.signIn === 'apiKey') return null;
      if (!text) return 'Enter the user name.';
      return text.includes(':') ? 'A user name has no colon.' : null;
    case 'sourceType':
      // Left out it would stay as it is, so an empty field must not look as if it went back to the usual one.
      if (stored && !text) return 'Enter the source type.';
      return /^[A-Za-z0-9_:.-]{0,100}$/.test(text) ? null : 'Use up to 100 letters, digits and _ : . -';
    case 'secret': {
      const name = secretName(kind, values);
      if (name && !values.secret && needsSecret(kind, values, stored)) return NEEDED[name];
      return (name === 'token' || name === 'apiKey') && /[^!-~]/.test(text) ? 'It has no spaces in it.' : null;
    }
    case 'caPem':
      if (text.includes('PRIVATE KEY')) {
        return 'This holds a private key. Paste the certificate alone, and replace the key if others can have seen it.';
      }
      return text === '' || certificates(text) ? null : 'Paste a certificate in PEM format, from BEGIN to END.';
    default:
      return null;
  }
}

/** The request: what is empty is left out, and a secret only goes along when one was typed. */
export function requestOf(kind: Kind, values: Values, enabled: boolean): DestinationRequest {
  const text = (field: Field) => values[field].trim() || undefined;
  const number = (field: Field) => (values[field].trim() ? Number(values[field]) : undefined);
  const caPem = text('caPem');
  let settings: DestinationRequest['settings'];
  if (kind === 'SYSLOG') {
    settings = {
      host: text('host'),
      port: number('port'),
      facility: number('facility'),
      structuredDataId: text('structuredDataId'),
      hostname: text('hostname'),
      caPem,
    };
  } else if (kind === 'ELASTIC') {
    const username = values.signIn === 'password' ? text('username') : undefined;
    settings = { url: text('url'), index: text('index'), username, caPem };
  } else if (kind === 'SPLUNK_HEC') settings = { url: text('url'), sourceType: text('sourceType'), caPem };
  else settings = { url: text('url'), caPem };
  const name = secretName(kind, values);
  // A password keeps the spaces somebody gave it.
  const secret = name === 'password' ? values.secret : values.secret.trim();
  return {
    name: values.name.trim(),
    kind,
    enabled,
    settings,
    ...(name && secret ? { secrets: { [name]: secret } } : {}),
  };
}

/** The request that changes nothing but the switch. What is secret stays, because it is left out. */
export const switched = ({ name, kind, settings }: Destination, enabled: boolean): DestinationRequest => ({
  name,
  kind,
  enabled,
  settings,
});

/** The field a refusal names, such as `settings.url: enter the path again`, with its message. */
export function refusedField(kind: Kind, message: string): { field: Field; message: string } | undefined {
  const [, where, rest] = /^([A-Za-z]+(?:\.[A-Za-z]+)?): (.+)$/s.exec(message) ?? [];
  if (!where) return undefined;
  let field = where.replace(/^settings\./, '');
  if (where === 'settings') field = kind === 'SYSLOG' ? 'host' : 'url';
  if (where.startsWith('secrets')) field = 'secret';
  const known = FIELDS[kind].find((each) => each === field);
  return known && { field: known, message: rest.charAt(0).toUpperCase() + rest.slice(1) };
}

/** 256 random bits, which a receiver takes as they are written. */
export const newSigningKey = () =>
  btoa(String.fromCodePoint(...crypto.getRandomValues(new Uint8Array(32)))).replaceAll('=', '');
