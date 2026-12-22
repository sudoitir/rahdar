/** An answer that is no success. */
export class Refusal {
  readonly status: number;
  readonly body: Record<string, unknown>;

  constructor(status: number, body: Record<string, unknown>) {
    this.status = status;
    this.body = body;
  }
}
/** The answer never comes: what the screen shows while it loads. */
export const NEVER = Symbol('never');
