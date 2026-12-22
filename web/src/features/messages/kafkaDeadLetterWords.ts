import { nameOf } from '../../kernel/api/resourceId.ts';
import type { DeadLetterDestination } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

/** How far a re-drive has gone, per partition; a topic nobody has re-driven says so. */
export function redrivenWords(destination: DeadLetterDestination): string {
  if (destination.redrivenThrough.length === 0) return 'Not re-driven yet';
  return destination.redrivenThrough
    .map((p) => `partition ${p.partition} to offset ${formatNumber(p.offset)}`)
    .join(', ');
}

/** Who named the topic a dead-letter topic; a name match says whether a record's headers have confirmed it. */
export function sourceWords(destination: DeadLetterDestination): string {
  switch (destination.source) {
    case 'broker':
      return 'Declared by the broker';
    case 'operator':
      return 'Mapped by an operator';
    case 'convention':
      return destination.evidence === 'headers' ? 'Confirmed by headers' : 'Matched by name';
    default:
      return destination.source;
  }
}

/**
 * The topics whose records land here, by name. Where none is known it says why: a naming rule reads one from the
 * name, a mapping without origins reads each record's headers, and a broker's row has none known.
 */
export function originWords(destination: DeadLetterDestination): string {
  if (destination.origins.length > 0) return destination.origins.map(nameOf).join(', ');
  if (destination.source === 'convention') {
    return destination.nameOrigin ? `${nameOf(destination.nameOrigin)} (from the topic's name)` : 'Unknown';
  }
  if (destination.source === 'operator') return "From each record's headers";
  return 'None known';
}
