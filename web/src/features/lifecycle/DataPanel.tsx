import { SegmentedControl } from '@mantine/core';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { Section } from '../../ui/Section.tsx';
import { HealthTable } from './HealthTable.tsx';
import { JobsTable } from './JobsTable.tsx';
import { RetentionTable } from './RetentionTable.tsx';

const TITLES = { retention: 'Retention and quotas', health: 'Storage health', jobs: 'Background jobs' } as const;

/** Administration → Data (ADR-0134): retention and quotas per store, the tables' storage health, and the background jobs. */
export function DataPanel() {
  const search = useSearch({ strict: false }) as { view?: string };
  const navigate = useNavigate();
  const view = search.view === 'health' || search.view === 'jobs' ? search.view : 'retention';

  return (
    <Section
      title={TITLES[view]}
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
            { value: 'jobs', label: 'Jobs' },
          ]}
        />
      }
    >
      {view === 'retention' ? <RetentionTable /> : null}
      {view === 'health' ? <HealthTable /> : null}
      {view === 'jobs' ? <JobsTable /> : null}
    </Section>
  );
}
