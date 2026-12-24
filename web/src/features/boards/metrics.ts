import { formatCount, formatExact, formatRate } from '../../kernel/metrics/axis.ts';
import type { Panel } from './api.ts';

export interface BoardMetric {
  id: string;
  /** As a title and in the picker. */
  label: string;
  /** Written after a figure; empty for a count. */
  unit: string;
  /** Fewer is worse, so a limit is reached from above. */
  fewerIsWorse?: boolean;
}

export const BOARD_METRICS: readonly BoardMetric[] = [
  { id: 'openbroker.backlog', label: 'Messages waiting', unit: '' },
  { id: 'openbroker.enqueued', label: 'Messages in', unit: '/s' },
  { id: 'openbroker.acknowledged', label: 'Messages out', unit: '/s' },
  { id: 'openbroker.expired', label: 'Messages expired', unit: '/s' },
  { id: 'openbroker.in_flight', label: 'Messages in flight', unit: '' },
  { id: 'openbroker.scheduled', label: 'Messages scheduled', unit: '' },
  { id: 'openbroker.consumer.count', label: 'Consumers', unit: '', fewerIsWorse: true },
];

/** A metric of a newer release is shown by its id. */
export const metricOf = (id: string | null | undefined): BoardMetric =>
  BOARD_METRICS.find((m) => m.id === id) ?? { id: id ?? '', label: id ?? '', unit: '' };

/** On an axis and at a line's end. */
export const short = (metric: BoardMetric) => (value: number) => {
  if (!metric.unit) return formatCount(value);
  // A slow trickle is not nothing, and a quarter is not 0.3.
  if (value > 0 && value < 1) return String(Number(value.toFixed(value < 0.01 ? 3 : 2)));
  return value >= 1_000 ? formatCount(value) : formatRate(value);
};

/** Where the whole number has room. */
export const exact = (metric: BoardMetric, value: number) =>
  `${metric.unit ? (value >= 1_000 ? formatExact(value) : short(metric)(value)) : formatExact(value)}${metric.unit}`;

const SPLIT_WORDS = { TOTAL: '', CLUSTER: ' by cluster', SUBSCRIPTION: ' by subscription' } as const;

/** The panel's own title, or what it asks for in words. */
export function titleOf(panel: Panel): string {
  if (panel.title) return panel.title;
  if (panel.kind === 'ALERTS') return 'Firing alerts';
  if (panel.kind === 'UNKNOWN') return 'Unknown panel';
  const of = panel.name ? ` · ${panel.name}` : '';
  const { label } = metricOf(panel.metric);
  if (panel.kind === 'TOP') {
    return `${label}, largest ${panel.splitBy === 'CLUSTER' ? 'clusters' : 'subscriptions'}${of}`;
  }
  return `${label}${panel.kind === 'CHART' ? SPLIT_WORDS[panel.splitBy ?? 'TOTAL'] : ''}${of}`;
}

/** What a value has reached: the worse of the panel's two limits, or neither. */
export function toneOf(panel: Panel, value: number | null | undefined): 'warning' | 'danger' | undefined {
  if (value == null) return undefined;
  const { fewerIsWorse } = metricOf(panel.metric);
  const reached = (limit: number | null | undefined) =>
    limit != null && (fewerIsWorse ? value <= limit : value >= limit);
  if (reached(panel.criticalAt)) return 'danger';
  return reached(panel.warnAt) ? 'warning' : undefined;
}
