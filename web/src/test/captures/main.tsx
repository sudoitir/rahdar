import { QueryClient } from '@tanstack/react-query';

// The application's own style sheets and fonts.
import '../../styles.ts';
import { renderApp } from '../appShell.tsx';
import { SCHEMES, type Scheme } from '../browser.tsx';
import { answer } from './answers.ts';
import { quietAnswer } from './quiet.ts';
import { SCREENS, type ScreenName } from './screens.ts';

/**
 * One screen of the real application over the one dataset, for `scripts/captures.ts` to photograph:
 * `?screen=dashboard&scheme=dark`, and `&quiet` for the same estate with nothing wrong. The queries run as they do against a server; `fetch` answers from `data.ts` and
 * the event stream opens and stays silent, so the header reads as a live page.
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

window.fetch = async (input, init) => {
  const url = new URL(input instanceof Request ? input.url : String(input), location.origin);
  const method = (init?.method ?? 'GET').toUpperCase();
  inFlight += 1;
  try {
    // A turn of the event loop, so a view passes through its loading state as it does for real.
    await new Promise((resolve) => setTimeout(resolve));
    const body = method === 'GET' ? respond(url) : undefined;
    if (body !== undefined) return Response.json(body);
    const what = `${method} ${url.pathname}${url.search}`;
    console.error(`No answer in src/test/captures/answers.ts for ${what}`);
    return Response.json({ type: 'about:blank', title: 'Not in the dataset', detail: what }, { status: 501 });
  } finally {
    inFlight -= 1;
  }
};

/** A stream that opens and says nothing. */
class SilentEventSource extends EventTarget {
  onopen: (() => void) | null = null;
  onerror: (() => void) | null = null;
  constructor() {
    super();
    queueMicrotask(() => this.onopen?.());
  }
  close() {}
}
window.EventSource = SilentEventSource as unknown as typeof EventSource;

const screen = params.get('screen') as ScreenName;
const scheme = params.get('scheme') as Scheme;
if (!(screen in SCREENS) || !SCHEMES.includes(scheme)) throw new Error(`No screen "${screen}" in "${scheme}"`);

renderApp(
  SCREENS[screen],
  new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity, gcTime: Infinity } } }),
  scheme,
);
