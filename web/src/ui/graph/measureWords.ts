import type { components } from '../../kernel/api/schema.d.ts';

/**
 * The words of a load figure, shared by every drawing that states one (the tile, the cell, the panel, the table): a number in
 * the words of its unit, a figure the system does not report as "Not reported" and never as zero, and the place of a value
 * against its limit. Pure and free of the app, so the diagram primitives and the screens read the same words.
 */
export type Measure = components['schemas']['TopologyMeasure'];
type Unit = Measure['unit'];

export const NOT_REPORTED = 'Not reported';

const IEC = ['B', 'KiB', 'MiB', 'GiB', 'TiB', 'PiB'] as const;
const COUNT = new Intl.NumberFormat('en-US');

function bytesWords(value: number): string {
  let scaled = Math.abs(value);
  let step = 0;
  while (scaled >= 1024 && step < IEC.length - 1) {
    scaled /= 1024;
    step += 1;
  }
  const digits = step === 0 || scaled >= 10 ? 0 : 1;
  const sign = value < 0 ? '-' : '';
  return sign + scaled.toFixed(digits) + ' ' + IEC[step];
}

function percentWords(ratio: number): string {
  const percent = ratio * 100;
  return (percent >= 10 || Number.isInteger(percent) ? Math.round(percent) : percent.toFixed(1)) + '%';
}

function durationWords(seconds: number): string {
  const total = Math.max(0, Math.round(seconds));
  const days = Math.floor(total / 86_400);
  const hours = Math.floor((total % 86_400) / 3_600);
  const minutes = Math.floor((total % 3_600) / 60);
  if (days > 0) return days + 'd ' + hours + 'h';
  if (hours > 0) return hours + 'h ' + minutes + 'm';
  if (minutes > 0) return minutes + 'm ' + (total % 60) + 's';
  return total + 's';
}

/** A number in the words of its unit: bytes in IEC, a ratio as a percent, seconds as a duration. */
export function unitWords(unit: Unit, value: number): string {
  switch (unit) {
    case 'bytes':
      return bytesWords(value);
    case 'ratio':
      return percentWords(value);
    case 'seconds':
      return durationWords(value);
    case 'records':
      return COUNT.format(value) + (value === 1 ? ' record' : ' records');
    case 'count':
      return COUNT.format(value);
  }
}

/** A measure's value alone, in the words of its unit; "Not reported" when the system did not report it, never zero. */
function plainValue(measure: Measure): string {
  if (measure.value === null || measure.value === undefined) return NOT_REPORTED;
  return (measure.atLeast ? 'at least ' : '') + unitWords(measure.unit, measure.value);
}

const hasFloor = (measure: Measure) => measure.limitKind === 'floor' && measure.limit != null;

/** Whether a value is on the wrong side of its limit: above a ceiling, or below a floor. */
export function beyondLimit(measure: Measure): boolean {
  if (measure.value === null || measure.value === undefined || measure.limit === null || measure.limit === undefined) {
    return false;
  }
  return measure.limitKind === 'floor' ? measure.value < measure.limit : measure.value > measure.limit;
}

/**
 * A measure's value as a box states it, short enough for the box: a floor (free space) reads "41 GiB free", and says
 * "under minimum" only when it is below it. The minimum itself is the panel's and the table's.
 */
export function measureValueWords(measure: Measure): string {
  const value = plainValue(measure);
  if (measure.value == null || !hasFloor(measure)) return value;
  return beyondLimit(measure) ? value + ', under minimum' : value + ' free';
}

/** A measure's value as a table cell states it: a floor with its minimum. */
export function measureCellWords(measure: Measure): string {
  const value = plainValue(measure);
  return measure.value != null && measure.limit != null && hasFloor(measure)
    ? value + ', minimum ' + unitWords(measure.unit, measure.limit)
    : value;
}

/** The panel's sentence: the value, and its limit where it has one. */
export function measureWords(measure: Measure): string {
  const value = measureCellWords(measure);
  if (measure.value === null || measure.value === undefined) {
    // The reason is said once: where it only repeats the value it is left out.
    return measure.reason && measure.reason !== value ? value + ': ' + measure.reason : value;
  }
  if (measure.limit === null || measure.limit === undefined || measure.limitKind === 'floor') return value;
  return value + ' of ' + unitWords(measure.unit, measure.limit);
}

/** How full a measure is, as a fraction of its limit (a ratio is its own fraction), or null when it has no scale. May exceed 1. */
export function measureFraction(measure: Measure): number | null {
  // A floor has no fill toward its limit: more of it is better, so a bar would read as danger.
  if (measure.value === null || measure.value === undefined || measure.limitKind === 'floor') return null;
  if (measure.limit !== null && measure.limit !== undefined && measure.limit > 0) return measure.value / measure.limit;
  return measure.unit === 'ratio' ? measure.value : null;
}

/** Which side of its limit a figure is on, in words. */
export const overWords = (measure: Measure): string =>
  measure.limitKind === 'floor' ? 'below its minimum' : 'over its limit';
