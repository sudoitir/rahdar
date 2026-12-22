import { useDebouncedValue } from '@mantine/hooks';
import { Text } from '@mantine/core';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { waitLabel } from '../../kernel/approvals/words.ts';
import type { OperationPlan } from '../../kernel/operations/api.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { coveredActions } from './actions.ts';
import { useGatedTypes, usePolicyPreview, type Draft, type Places, type Policy, type PolicyChange } from './api.ts';
import { Blocker } from './parts.tsx';
import classes from './Policies.module.css';
import { differences, draftOf, gaps, sizeText, whatText, whereText } from './policy.ts';

const SHOWN = 8;

/** The actions the policy covers of those known here, for one that names them by how they start. */
function Actions({ draft }: Readonly<{ draft: Draft }>) {
  const types = useGatedTypes();
  if (!types.data || !draft.types.some((type) => type.endsWith('*'))) return null;
  const covered = coveredActions(draft.types, types.data);
  return (
    <div>
      <Text size="sm">{covered.length === 1 ? '1 action here' : `${covered.length} actions here`}</Text>
      <ul className={classes.actions} aria-label="Actions it covers here">
        {covered.slice(0, SHOWN).map((action) => (
          <li key={action}>{action}</li>
        ))}
        {covered.length > SHOWN ? <li>and {covered.length - SHOWN} more</li> : null}
      </ul>
    </div>
  );
}

function outcomeText(plan: OperationPlan): string {
  return plan.outcome === 'HOLD' ? 'A second person must approve this first.' : 'It takes effect at once.';
}

/** What the server says would happen if the policy were saved as it stands. */
function Verdict({ change, wrong }: Readonly<{ change: PolicyChange | null; wrong?: string }>) {
  const preview = usePolicyPreview(change);
  if (wrong) return <Text size="sm">{wrong}</Text>;
  if (preview.isPending) return <Text size="sm">Checking what saving does…</Text>;
  if (preview.isError) {
    if (problemSlug(preview.error) === 'stale-preview') {
      return <Text size="sm">Somebody changed this policy meanwhile.</Text>;
    }
    if (preview.error.fieldErrors.length > 0) {
      return (
        <Notice tone="warning" title="It cannot be saved like this">
          {preview.error.fieldErrors.map((problem) => problem.message).join(' ')}
        </Notice>
      );
    }
    return <Blocker error={preview.error} onRetry={() => void preview.refetch()} />;
  }
  const plan = preview.data;
  if (plan.outcome === 'DENY') {
    return (
      <Notice tone="warning" title="It cannot be saved now">
        {plan.reason ?? 'The change would be refused.'}
      </Notice>
    );
  }
  return (
    <>
      <Text size="sm" fw="strong">
        {outcomeText(plan)}
      </Text>
      {plan.effect?.detail ? <Text size="sm">{plan.effect.detail}</Text> : null}
    </>
  );
}

/** The change once nothing was typed for a moment. By its text: it is a new object with every key press. */
function useSettled(change: PolicyChange | null): PolicyChange | null {
  const text = change ? JSON.stringify(change) : '';
  const [settled] = useDebouncedValue(text, 300);
  return settled ? (JSON.parse(settled) as PolicyChange) : null;
}

/** What the policy adds up to while it is written: what it covers, what it changes, and what saving it does. */
export function PolicySummary({
  draft,
  base,
  places,
  change,
  wrong,
  unchanged,
}: Readonly<{
  draft: Draft;
  base?: Policy;
  places: Places;
  /** What saving would ask for; none while something is wrong. */
  change: PolicyChange | null;
  /** The first thing to put right before it can be saved. */
  wrong?: string;
  /** Nothing to save: the button says so. */
  unchanged: boolean;
}>) {
  const settled = useSettled(unchanged ? null : change);
  const missing = gaps(draft, places);
  const changed = base ? differences(draftOf(base), draft, places) : [];
  return (
    <div className={classes.sum}>
      <Section title="What this policy does">
        <DescriptionList
          stacked
          items={[
            { term: 'Holds', value: whatText(draft, SHOWN) || 'Nothing yet' },
            { term: 'Where', value: whereText(draft, places) },
            { term: 'Size', value: sizeText(draft) },
            {
              term: 'Waits at most',
              value: Number.isFinite(draft.ttlSeconds) ? waitLabel(draft.ttlSeconds) : 'Not set',
            },
          ]}
        />
        <Actions draft={draft} />
        {missing.length > 0 ? (
          <ul className={classes.gaps} aria-label="What it does not cover">
            {missing.map((gap) => (
              <li key={gap}>{gap}</li>
            ))}
          </ul>
        ) : null}
      </Section>
      {changed.length > 0 ? (
        <Section title="What you change">
          <DescriptionList
            stacked
            items={changed.map((row) => ({ term: row.field, value: row.after, hint: `Was: ${row.before}` }))}
          />
        </Section>
      ) : null}
      {unchanged ? null : (
        <Section title="When you save">
          <div className={classes.verdict} role="status" aria-label="When you save">
            <Verdict change={settled} wrong={wrong} />
          </div>
        </Section>
      )}
    </div>
  );
}
