import { ApiError, OperationHeldError, csrfToken } from '../api/request.ts';

/**
 * Reports an unexpected error of this page to the server's log (ADR-0271). Nothing here is shown to the user, awaited
 * or retried, and nothing here can raise: a reporter that fails is silent. It sends only the declared fields: no DOM
 * text, no form value, no query or hash, no response body.
 */
export type ConsoleErrorKind = 'ROUTE' | 'UNCAUGHT' | 'REJECTION';

/** The body of `POST /api/v1/diagnostics/console-errors`. */
interface ConsoleErrorReport {
  kind: ConsoleErrorKind;
  message: string;
  stack: string | null;
  route: string;
  clientBuild: string | null;
  occurredAt: string;
  repeats: number;
}

const ENDPOINT = '/api/v1/diagnostics/console-errors';
const MESSAGE_LIMIT = 1_000;
const STACK_LIMIT = 16_000;
const FOLD_WINDOW_MS = 5 * 60_000;
const DISTINCT_LIMIT = 25;
/** After one of these the server will not take more from this page load. */
const STOP_STATUSES = new Set([401, 403, 429]);

interface Fold {
  windowEnd: number;
  count: number;
  latest: ConsoleErrorReport;
}

let installed = false;
let clientBuild: () => string | null = () => null;
let stopped = false;
let busy = false;
const seen = new WeakSet<object>();
const folds = new Map<string, Fold>();

function cut(text: string, limit: number): string {
  return text.length > limit ? text.slice(0, limit) : text;
}

function isObject(value: unknown): value is object {
  return typeof value === 'object' && value !== null;
}

function onLoginRoute(): boolean {
  const path = globalThis.location.pathname;
  return path === '/login' || path.startsWith('/login/');
}

/** What is never sent: a failed call (the server logged it), a held operation, an abort and the benign resize loop. */
function ignored(error: unknown): boolean {
  if (error instanceof ApiError || error instanceof OperationHeldError) return true;
  if (!isObject(error)) return false;
  const { name, message } = error as { name?: unknown; message?: unknown };
  return name === 'AbortError' || (typeof message === 'string' && message.startsWith('ResizeObserver loop'));
}

/**
 * The text without this page's address fragment, raw or decoded: Message search keeps the operator's query there,
 * and an error that quotes `location.href` must not carry it to the log.
 */
function withoutFragment(text: string): string {
  const { hash } = globalThis.location;
  if (hash.length <= 1) return text;
  let out = text.replaceAll(hash, '');
  try {
    const decoded = decodeURIComponent(hash);
    if (decoded.length > 1) out = out.replaceAll(decoded, '');
  } catch {
    // A malformed escape has no decoded form to remove.
  }
  return out;
}

function describe(error: unknown): { message: string; stack: string | null } {
  if (error instanceof Error) {
    return {
      message: cut(withoutFragment(`${error.name}: ${error.message}`), MESSAGE_LIMIT),
      stack: error.stack ? cut(withoutFragment(error.stack), STACK_LIMIT) : null,
    };
  }
  return { message: cut(withoutFragment(String(error)), MESSAGE_LIMIT), stack: null };
}

function fingerprint(report: ConsoleErrorReport): string {
  const frame = report.stack?.split('\n').find((line) => line.trimStart().startsWith('at ') || line.includes('@'));
  return [report.kind, report.message, frame ?? ''].join('\u0000');
}

function send(report: ConsoleErrorReport, repeats: number): void {
  if (stopped) return;
  const headers: Record<string, string> = { 'Content-Type': 'application/json' };
  const token = csrfToken();
  if (token) headers['X-XSRF-TOKEN'] = token;
  fetch(ENDPOINT, {
    method: 'POST',
    keepalive: true,
    credentials: 'same-origin',
    headers,
    body: JSON.stringify({ ...report, repeats }),
  })
    .then((response) => {
      if (STOP_STATUSES.has(response.status)) stopped = true;
    })
    .catch(() => undefined);
}

function fold(report: ConsoleErrorReport): void {
  const key = fingerprint(report);
  const now = Date.now();
  const entry = folds.get(key);
  if (!entry) {
    if (folds.size >= DISTINCT_LIMIT) return;
    folds.set(key, { windowEnd: now + FOLD_WINDOW_MS, count: 0, latest: report });
    send(report, 0);
  } else if (now < entry.windowEnd) {
    entry.count += 1;
    entry.latest = report;
  } else {
    const repeats = entry.count;
    entry.count = 0;
    entry.latest = report;
    entry.windowEnd = now + FOLD_WINDOW_MS;
    send(report, repeats);
  }
}

/** On leaving the page, the folded occurrences go as one line each. */
function flush(): void {
  try {
    for (const entry of folds.values()) {
      if (entry.count > 0) {
        const repeats = entry.count;
        entry.count = 0;
        send(entry.latest, repeats);
      }
    }
  } catch {
    // The reporter never raises.
  }
}

/** Reports one error of this page. Never throws, never reports the same error object twice. */
export function reportConsoleError(kind: ConsoleErrorKind, error: unknown): void {
  if (busy || stopped) return;
  busy = true;
  try {
    if (ignored(error) || onLoginRoute()) return;
    if (isObject(error)) {
      if (seen.has(error)) return;
      seen.add(error);
    }
    const { message, stack } = describe(error);
    fold({
      kind,
      message,
      stack,
      route: globalThis.location.pathname,
      clientBuild: clientBuild(),
      occurredAt: new Date().toISOString(),
      repeats: 0,
    });
  } catch {
    // The reporter never raises, and a failure inside it is not itself reported.
  } finally {
    busy = false;
  }
}

/** Listens for uncaught errors and unhandled rejections of the window, once; a second call changes nothing. */
export function installConsoleErrorReporter(options: { clientBuild: () => string | null }): void {
  if (installed) return;
  installed = true;
  clientBuild = options.clientBuild;
  globalThis.addEventListener('error', (event: ErrorEvent) => {
    // A cross-origin "Script error." has no error object: nothing useful to say.
    if (event.error != null) reportConsoleError('UNCAUGHT', event.error);
  });
  globalThis.addEventListener('unhandledrejection', (event: PromiseRejectionEvent) => {
    reportConsoleError('REJECTION', event.reason);
  });
  globalThis.addEventListener('pagehide', flush);
}
