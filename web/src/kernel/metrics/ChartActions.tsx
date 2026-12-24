import { useSlot, type ChartShown } from '../slots.ts';

/** What other features offer to do with a chart, in its heading: nothing when none does. */
export function ChartActions({ title, charts }: Readonly<{ title: string; charts: readonly ChartShown[] }>) {
  return useSlot('chart.actions').map(({ id, Component }) => <Component key={id} title={title} charts={charts} />);
}
