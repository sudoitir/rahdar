import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest';

type Requests = typeof import('../api/request.ts');
type Reporter = typeof import('./report.ts');

const fetchMock = vi.fn();
let reporter: Reporter;
// Loaded after each module reset, so `instanceof` sees the same classes as the reporter.
let requests: Requests;
let addSpy: MockInstance<typeof globalThis.addEventListener>;

function bodies(): Record<string, unknown>[] {
  return fetchMock.mock.calls.map(([, init]) => JSON.parse((init as RequestInit).body as string));
}

function fail(message = 'boom'): Error {
  const error = new Error(message);
  error.stack = `Error: ${message}\n    at View (https://x.test/assets/index-1.js:1:2)`;
  return error;
}

beforeEach(async () => {
  vi.resetModules();
  vi.useFakeTimers();
  vi.setSystemTime(new Date('2026-12-19T14:00:00.000Z'));
  fetchMock.mockReset();
  fetchMock.mockResolvedValue({ status: 202 });
  vi.stubGlobal('fetch', fetchMock);
  document.cookie = 'XSRF-TOKEN=tok123';
  globalThis.history.pushState({}, '', '/clusters/c1/queues?filter=orders#top');
  addSpy = vi.spyOn(globalThis, 'addEventListener');
  requests = await import('../api/request.ts');
  reporter = await import('./report.ts');
  reporter.installConsoleErrorReporter({ clientBuild: () => '2026.12.8' });
});

afterEach(() => {
  // Each test loads a fresh reporter; the one before must stop listening.
  for (const [type, listener] of addSpy.mock.calls) globalThis.removeEventListener(type, listener);
  addSpy.mockRestore();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT';
});

describe('console error reporter', () => {
  it('sends the declared fields of a route error, with keepalive and the CSRF header', () => {
    reporter.reportConsoleError('ROUTE', fail());
    expect(fetchMock).toHaveBeenCalledOnce();
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/api/v1/diagnostics/console-errors');
    expect(init.method).toBe('POST');
    expect(init.keepalive).toBe(true);
    expect((init.headers as Record<string, string>)['X-XSRF-TOKEN']).toBe('tok123');
    expect(bodies()[0]).toEqual({
      kind: 'ROUTE',
      message: 'Error: boom',
      stack: expect.stringContaining('at View'),
      route: '/clusters/c1/queues',
      clientBuild: '2026.12.8',
      occurredAt: '2026-12-19T14:00:00.000Z',
      repeats: 0,
    });
  });

  it('drops the address fragment, raw or decoded, from the message and the stack', () => {
    globalThis.history.replaceState({}, '', "/search#q=SELECT%20*%20FROM%20orders%20WHERE%20id%20%3D%20'42'");
    const hash = globalThis.location.hash;
    const error = new Error(`bad link ${globalThis.location.href} or ${decodeURIComponent(hash)}`);
    error.stack = `Error: at ${hash}\n    at View (https://x.test/assets/index-1.js:1:2)`;
    reporter.reportConsoleError('ROUTE', error);
    const body = JSON.stringify(bodies()[0]);
    expect(body).not.toContain('orders');
    expect(body).not.toContain('SELECT');
    expect(body).toContain('"route":"/search"');
  });

  it('reports a window error and an unhandled rejection', () => {
    globalThis.dispatchEvent(new ErrorEvent('error', { error: fail('click') }));
    const rejection = new Event('unhandledrejection') as Event & { reason: unknown };
    rejection.reason = fail('later');
    globalThis.dispatchEvent(rejection);
    expect(bodies().map((b) => [b.kind, b.message])).toEqual([
      ['UNCAUGHT', 'Error: click'],
      ['REJECTION', 'Error: later'],
    ]);
  });

  it('reports a rejection that is not an Error by its text, with no stack', () => {
    const rejection = new Event('unhandledrejection') as Event & { reason: unknown };
    rejection.reason = 'plain';
    globalThis.dispatchEvent(rejection);
    expect(bodies()[0]).toMatchObject({ kind: 'REJECTION', message: 'plain', stack: null });
  });

  it('sends nothing for a failed call, a held operation, an abort, the resize loop or an error with no object', () => {
    reporter.reportConsoleError('ROUTE', new requests.ApiError(500, { title: 'Boom' }));
    reporter.reportConsoleError(
      'ROUTE',
      new requests.OperationHeldError({ summary: 'x' } as ConstructorParameters<typeof requests.OperationHeldError>[0]),
    );
    const abort = new Error('aborted');
    abort.name = 'AbortError';
    reporter.reportConsoleError('UNCAUGHT', abort);
    reporter.reportConsoleError('UNCAUGHT', new Error('ResizeObserver loop completed with undelivered notifications.'));
    globalThis.dispatchEvent(new ErrorEvent('error', { message: 'Script error.' }));
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('sends nothing on the sign-in page', () => {
    globalThis.history.pushState({}, '', '/login');
    reporter.reportConsoleError('ROUTE', fail());
    globalThis.history.pushState({}, '', '/login/second-factor');
    reporter.reportConsoleError('ROUTE', fail('other'));
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('reports one error object once', () => {
    const error = fail();
    reporter.reportConsoleError('ROUTE', error);
    reporter.reportConsoleError('ROUTE', error);
    reporter.reportConsoleError('UNCAUGHT', error);
    expect(fetchMock).toHaveBeenCalledOnce();
  });

  it('folds 40 occurrences into the first and one line of 39 repeats on leaving the page', () => {
    for (let i = 0; i < 40; i += 1) reporter.reportConsoleError('ROUTE', fail());
    expect(fetchMock).toHaveBeenCalledOnce();
    globalThis.dispatchEvent(new Event('pagehide'));
    expect(bodies().map((b) => b.repeats)).toEqual([0, 39]);
    globalThis.dispatchEvent(new Event('pagehide'));
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('carries the count on the next occurrence after the window', () => {
    for (let i = 0; i < 4; i += 1) reporter.reportConsoleError('ROUTE', fail());
    vi.advanceTimersByTime(5 * 60_000 + 1);
    reporter.reportConsoleError('ROUTE', fail());
    expect(bodies().map((b) => b.repeats)).toEqual([0, 3]);
  });

  it('sends at most 25 distinct errors per page load', () => {
    for (let i = 0; i < 30; i += 1) reporter.reportConsoleError('ROUTE', fail(`distinct ${i}`));
    expect(fetchMock).toHaveBeenCalledTimes(25);
  });

  it.each([401, 403, 429])('stops for the page load after a %i', async (status) => {
    fetchMock.mockResolvedValue({ status });
    reporter.reportConsoleError('ROUTE', fail('first'));
    await vi.advanceTimersByTimeAsync(0);
    reporter.reportConsoleError('ROUTE', fail('second'));
    expect(fetchMock).toHaveBeenCalledOnce();
  });

  it('swallows a rejected fetch and a 413, and never retries', async () => {
    fetchMock.mockRejectedValueOnce(new TypeError('offline'));
    reporter.reportConsoleError('ROUTE', fail('one'));
    await vi.advanceTimersByTimeAsync(0);
    fetchMock.mockResolvedValueOnce({ status: 413 });
    reporter.reportConsoleError('ROUTE', fail('two'));
    await vi.advanceTimersByTimeAsync(0);
    reporter.reportConsoleError('ROUTE', fail('three'));
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it('does not report an error raised inside the reporter', () => {
    fetchMock.mockImplementationOnce(() => {
      throw fail('inside');
    });
    expect(() => reporter.reportConsoleError('ROUTE', fail('outer'))).not.toThrow();
    expect(fetchMock).toHaveBeenCalledOnce();
  });

  it('adds one listener of each kind however often it is installed', () => {
    reporter.installConsoleErrorReporter({ clientBuild: () => null });
    const added = addSpy.mock.calls.map(([type]: [string, ...unknown[]]) => type);
    expect(added.filter((t) => t === 'error')).toHaveLength(1);
    expect(added.filter((t) => t === 'unhandledrejection')).toHaveLength(1);
  });
});
