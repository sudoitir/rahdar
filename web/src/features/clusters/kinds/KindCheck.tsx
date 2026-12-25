import { DescriptionList, type DescriptionItem } from '../../../ui/DescriptionList.tsx';
import { Notice } from '../../../ui/Notice.tsx';
import type { PluginClusterCheck } from './api.ts';

/** The facts a plugin tells of its cluster, as a list: two with one name are one line. */
export function factItems(facts: PluginClusterCheck['facts']): DescriptionItem[] {
  const byLabel = new Map<string, string[]>();
  for (const { label, value } of facts) byLabel.set(label, [...(byLabel.get(label) ?? []), value]);
  return [...byLabel].map(([term, values]) => ({ term, value: values.join(', ') }));
}

/** What a check of the connection found: why it did not pass, or what answered. */
export function KindCheck({ check }: Readonly<{ check: PluginClusterCheck }>) {
  if (!check.passed) {
    return (
      <Notice title="The check did not pass" tone="danger">
        {check.message ?? 'The service did not say why.'}
      </Notice>
    );
  }
  const items = [...(check.version ? [{ term: 'Version', value: check.version }] : []), ...factItems(check.facts)];
  return (
    <>
      <Notice
        title={
          check.health === 'OK' || !check.health ? 'The service answered' : 'The service answered, and is not healthy'
        }
        tone={check.health === 'OK' || !check.health ? 'info' : 'warning'}
      >
        {check.message ?? 'It took the sign-in. Nothing is saved yet.'}
      </Notice>
      {items.length > 0 ? <DescriptionList label="What the check found" items={items} /> : null}
    </>
  );
}
