import { Anchor, Stack } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Section } from '../../ui/Section.tsx';
import type { SearchClusterPlan, SearchEstimate, SearchPlan } from './api.ts';
import { SYSTEM_WORD } from './scopeLabels.ts';
import { formatNumber } from '../../ui/number.ts';

const SOURCE_WORD = { BROKER: 'Live', INDEX: 'Index', MIXED: 'Mixed' } as const;
const TIME_BOUND_WORD = {
  SEEK: 'Seeks to the time',
  SELECTOR: 'In the selector',
  SCAN: 'Scanned',
  NONE: 'No time bound',
} as const;

function estimateWords(e: SearchEstimate): string {
  return e.messages === null
    ? `Estimate unavailable${e.unavailableReason ? `: ${e.unavailableReason}` : ''}`
    : `About ${formatNumber(e.messages)} messages`;
}

function codes(items: readonly string[]) {
  return items.length === 0 ? (
    'Nothing'
  ) : (
    <span>
      {items.map((p, i) => (
        <span key={p}>
          {i > 0 ? ', ' : ''}
          <code>{p}</code>
        </span>
      ))}
    </span>
  );
}

/** Capture would change the answer where a target was refused or is read by scanning. */
function capturable(c: SearchClusterPlan): boolean {
  return c.targets.some((t) => t.refused !== null) || c.timeBound === 'SCAN';
}

/**
 * What the planner decided for each cluster, in words (design 2.5): where the rows come from, what the broker filters
 * and what Rahdar evaluates itself, how the time bound is applied, and the estimate. Read before a run it explains the
 * cost; read after it explains the answer.
 */
export function PlanTab({ plan }: Readonly<{ plan: SearchPlan | null }>) {
  if (!plan || plan.clusters.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="No plan yet"
        description="Run a search and the plan for each cluster appears here: what the broker filters and what Rahdar evaluates."
      />
    );
  }
  return (
    <Stack gap="lg">
      {plan.clusters.map((c) => (
        <Section key={c.cluster.id} headingLevel={3} title={`${c.cluster.name} ${SYSTEM_WORD[c.cluster.system]}`}>
          <DescriptionList
            columns={2}
            label={`Plan for ${c.cluster.name}`}
            items={[
              { term: 'Source', value: SOURCE_WORD[c.source] },
              { term: 'Pushed to the broker', value: codes(c.pushed) },
              { term: 'Evaluated by Rahdar', value: codes(c.scanned) },
              { term: 'Time bound', value: TIME_BOUND_WORD[c.timeBound] },
              { term: 'Estimate', value: estimateWords(c.estimate) },
              ...(capturable(c)
                ? [
                    {
                      term: 'Index coverage',
                      value: (
                        <Anchor component={Link} to={`/clusters/${c.cluster.id}/settings?tab=sql-index`} size="sm">
                          Message index settings
                        </Anchor>
                      ),
                    },
                  ]
                : []),
            ]}
          />
          {c.notices.length > 0 ? (
            <ul aria-label={`Notes for ${c.cluster.name}`}>
              {c.notices.map((n) => (
                <li key={n.code}>{n.message}</li>
              ))}
            </ul>
          ) : null}
        </Section>
      ))}
    </Stack>
  );
}
