import { SegmentedControl } from '@mantine/core';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { Section } from '../../ui/Section.tsx';
import { HealthTable } from './HealthTable.tsx';
import { RetentionTable } from './RetentionTable.tsx';

/** Administration → Data (ADR-0134): retention and quotas per store, and the tables' storage health. */
export function DataPanel() {
  const search = useSearch({ strict: false }) as { view?: string };
  const navigate = useNavigate();
  const view = search.view === 'health' ? 'health' : 'retention';

  return (
    <Section
      title={view === 'health' ? 'Storage health' : 'Retention and quotas'}
      actions={
        <SegmentedControl
          aria-label="Data view"
          value={view}
          onChange={(v) =>
            navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, view: v }), replace: true })
          }
          data={[
            { value: 'retention', label: 'Retention' },
            { value: 'health', label: 'Storage health' },
          ]}
        />
      }
    >
      {view === 'retention' ? <RetentionTable /> : <HealthTable />}
    </Section>
  );
}
