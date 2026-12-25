import { useEstateClusters, type EstateCluster } from '../../../kernel/clusters/estateClusters.ts';
import { TroubleRows } from '../../../kernel/lanes/TroubleRows.tsx';
import type { Trouble } from '../../../kernel/lanes/trouble.ts';
import { Section } from '../../../ui/Section.tsx';
import { ESTATE_TONE } from '../clusterHealth.ts';

const toneOf = ({ health }: EstateCluster): Trouble['tone'] => {
  const tone = ESTATE_TONE[health];
  return tone === 'neutral' ? 'quiet' : tone;
};

const rowOf = (cluster: EstateCluster): Trouble => ({
  key: cluster.id,
  kind: 'cluster',
  name: cluster.name,
  clusterId: cluster.id,
  clusterName: cluster.name,
  tone: toneOf(cluster),
  gravity: 0,
  fact: [cluster.healthWord, cluster.cause?.replace(/\.$/, '')].filter(Boolean).join(': '),
  place: cluster.system,
  silent: cluster.health === 'UNREACHABLE',
  since: null,
  to: `/clusters/${cluster.id}`,
});

/**
 * On the Dashboard, the clusters whose kind a plugin adds: those that need somebody, or all of them in an estate that has no
 * message broker, whose Dashboard would otherwise be empty.
 */
export function KindClusterRows() {
  const { data } = useEstateClusters();
  const added = (data ?? []).filter((cluster) => cluster.place === 'plugin');
  const alone = added.length === data?.length;
  const shown = alone ? added : added.filter((cluster) => cluster.health !== 'OK');
  if (shown.length === 0) return null;
  return (
    <Section title={alone ? 'Clusters' : 'Clusters that need you'}>
      <TroubleRows items={shown.map(rowOf)} />
    </Section>
  );
}
