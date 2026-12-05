import { nameOf } from '../../kernel/api/resourceId.ts';
import type { DeadLetterDestination } from './api.ts';

/** How far a re-drive has gone, per partition; a topic nobody has re-driven says so. */
export function redrivenWords(destination: DeadLetterDestination): string {
  if (destination.redrivenThrough.length === 0) return 'Not re-driven yet';
  return destination.redrivenThrough
    .map((p) => `partition ${p.partition} to offset ${p.offset.toLocaleString()}`)
    .join(', ');
}

/** The topics whose records land here, by name; none known is said, not left blank. */
export function originWords(destination: DeadLetterDestination): string {
  return destination.origins.length === 0 ? 'None known' : destination.origins.map(nameOf).join(', ');
}
