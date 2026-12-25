import { QueryClient } from '@tanstack/react-query';

// The application's own style sheets and fonts.
import '../../styles.ts';
import { renderApp } from '../appShell.tsx';
import { SCHEMES, type Scheme } from '../browser.tsx';
import { answer } from './answers.ts';
import { approvalsAnswer } from './approvals.ts';
import { connectorsAnswer } from './connectors.ts';
import { destinationsAnswer } from './destinations.ts';
import { holdsAnswer } from './holds.ts';
import { integrityAnswer } from './integrity.ts';
import { noticesAnswer } from './notices.ts';
import { pluginsAnswer } from './plugins.ts';
import { quietAnswer } from './quiet.ts';
import { NEVER, Refusal } from './refusal.ts';
import { NOW_ISO, SCREENS, type ScreenName } from './screens.ts';
import { serviceAccountsAnswer } from './serviceAccounts.ts';
import { SilentEventSource } from './stream.ts';

/**
 * One screen of the real application over the one dataset, for `scripts/captures.ts` to photograph:
 * `?screen=dashboard&scheme=dark`, and `&quiet` for the same estate with nothing wrong. A screen about approvals or legal holds takes
 * its state from `&case=<name>` (`approvals.ts`, `plugins.ts`, `notices.ts`, `holds.ts`, `integrity.ts`, `destinations.ts`). The queries run as they do against a server; `fetch` answers from
 * `data.ts` and the event stream opens and stays silent, so the header reads as a live page.
 */
declare global {
  interface Window {
    /** What the runner asks of the page. */
    harness: typeof harness;
  }
}

/** How many requests are still being answered. */
let inFlight = 0;

const harness = {
  /** Downloads every declared face, used yet or not, so no text is redrawn later. */
  loadFonts: async () => {
    await Promise.all([...document.fonts].map((face) => face.load().catch(() => undefined)));
  },
  /** The whole picture as text, to tell when it stops changing; empty while a request is being answered. */
  picture: () => {
    if (inFlight > 0) return '';
    const boxes = [...document.querySelectorAll('body *')].map((el) => {
      const r = el.getBoundingClientRect();
      return [r.x, r.y, r.width, r.height].map((n) => n.toFixed(1)).join(',');
    });
    return `${document.body.innerText}|${boxes.join(';')}`;
  },
  /** How much is out of sight: of the page, or of a scrolling box at least half the window wide. */
  hidden: () => {
    const boxes = [...document.querySelectorAll('body *')].filter((el) => {
      const overflow = getComputedStyle(el).overflowY;
      return (overflow === 'auto' || overflow === 'scroll') && el.clientWidth >= window.innerWidth / 2;
    });
    return Math.max(0, ...[document.documentElement, ...boxes].map((el) => el.scrollHeight - el.clientHeight));
  },
};
window.harness = harness;

const params = new URLSearchParams(location.search);
const respond = params.has('quiet') ? quietAnswer : answer;
const shown = params.get('screen') ?? '';
const state = params.get('case') ?? '';

/** The answer of a screen's own state first, then the estate's, which only reads. */
function answerTo(method: string, url: URL, sent: unknown): unknown {
  let own: unknown;
  if (shown.startsWith('approvals')) own = approvalsAnswer(state, method, url, sent);
  if (shown.startsWith('connectors')) own = connectorsAnswer(method, url);
  if (shown.startsWith('holds')) own = holdsAnswer(state, method, url);
  if (shown.startsWith('destinations')) own = destinationsAnswer(state, method, url);
  if (shown === 'service-accounts') own = serviceAccountsAnswer(state, method, url);
  if (shown === 'integrity') own = integrityAnswer(state, method, url);
  if (shown === 'approval-plugin') own = pluginsAnswer(state, method, url);
  if (shown === 'approval-notices') own = noticesAnswer(state, method, url);
  // The one write a state makes: what no consumers mean for a queue, whose toast offers Undo.
  if (method === 'PUT' && url.pathname.endsWith('/quiet-mark')) own = { quietUpTo: 1000, by: 'you', at: NOW_ISO };
  return own ?? (method === 'GET' ? respond(url) : undefined);
}

window.fetch = async (input, init) => {
  const url = new URL(input instanceof Request ? input.url : String(input), location.origin);
  const method = (init?.method ?? 'GET').toUpperCase();
  const body = answerTo(method, url, init?.body);
  // Not counted as being answered: the picture settles on what the screen shows meanwhile.
  if (body === NEVER) return new Promise<Response>(() => {});
  inFlight += 1;
  try {
    // A turn of the event loop, so a view passes through its loading state as it does for real.
    await new Promise((resolve) => setTimeout(resolve));
    if (body instanceof Refusal) return Response.json(body.body, { status: body.status });
    if (body !== undefined) return Response.json(body);
    const what = `${method} ${url.pathname}${url.search}`;
    console.error(`No answer in src/test/captures/answers.ts for ${what}`);
    return Response.json({ type: 'about:blank', title: 'Not in the dataset', detail: what }, { status: 501 });
  } finally {
    inFlight -= 1;
  }
};

window.EventSource = SilentEventSource as unknown as typeof EventSource;

const screen = params.get('screen') as ScreenName;
const scheme = params.get('scheme') as Scheme;
if (!(screen in SCREENS) || !SCHEMES.includes(scheme)) throw new Error(`No screen "${screen}" in "${scheme}"`);

renderApp(
  SCREENS[screen],
  new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity, gcTime: Infinity } } }),
  scheme,
);
