/** A stream that opens and says nothing: without one, the page says after three seconds that it lost its live updates. */
export class SilentEventSource extends EventTarget {
  onopen: (() => void) | null = null;
  onerror: (() => void) | null = null;
  constructor() {
    super();
    queueMicrotask(() => this.onopen?.());
  }
  close() {}
}
