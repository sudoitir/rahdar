import metrics from './catalogue.json';

/** One of Rahdar's own metrics of a subscription, as the server lists it. */
export interface CatalogueMetric {
  id: string;
  /** As a title and in the picker. */
  label: string;
  /** What it measures, for whoever chooses it. */
  description: string;
  unit: 'count' | 'per_second';
  /** Its samples are stored, so it has a chart. */
  history: boolean;
  /** Fewer is worse, so a limit is reached from above. */
  fewerIsWorse: boolean;
}

/** Written by `MetricCatalogueTest` from the server's own list; change it there. */
export const METRICS = metrics as readonly CatalogueMetric[];

export const metricById = (id: string | null | undefined): CatalogueMetric | undefined =>
  METRICS.find((m) => m.id === id);
