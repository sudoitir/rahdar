import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import type { DescriptionItem } from '../../ui/DescriptionList.tsx';
import { useCan } from '../auth/useCan.ts';
import type { HeldOperationDetail } from './api.ts';
import { effectLabel, waitLabel } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

type PolicyRule = NonNullable<HeldOperationDetail['policyRule']>;

/** The id the server gives the rule that holds changes to approvals although no policy covers them. */
const INTEGRITY = 'integrity';

/** The most it may affect when it runs, rounded up as the server does. */
export const growthLimit = (approved: number, tolerancePct: number) =>
  approved + Math.ceil((approved * tolerancePct) / 100);

function HeldBy({ rule }: Readonly<{ rule: PolicyRule }>) {
  const { can } = useCan();
  return (
    <>
      {rule.policies.map((policy) => {
        const name =
          policy.id === INTEGRITY
            ? 'The built-in rule for changes to approvals'
            : `${policy.name}, version ${policy.version}`;
        return (
          <div key={policy.id}>
            {policy.id !== INTEGRITY && can('approval:manage') ? (
              <Anchor component={Link} to={`/admin/approvals/${policy.id}`} size="sm">
                {name}
              </Anchor>
            ) : (
              name
            )}
          </div>
        );
      })}
    </>
  );
}

function growth({ effect }: HeldOperationDetail, rule: PolicyRule): Pick<DescriptionItem, 'value' | 'hint'> {
  // A count of 0 also stands for one that is not known, so no figure is worked out from it.
  if (!effect || effect.count === 0 || rule.tolerancePct === 0) return { value: 'No more than approved' };
  const most = growthLimit(effect.count, rule.tolerancePct);
  return {
    value: `Up to ${effectLabel({ count: most, unit: effect.unit })}`,
    hint: `${formatNumber(effect.count)} as approved, plus ${rule.tolerancePct}%`,
  };
}

function secondFactor(detail: HeldOperationDetail, rule: PolicyRule): string {
  if (!rule.mfaRequired) return 'Not required';
  if (!detail.canDecide) return 'Required to approve';
  return detail.mfaVerified ? 'Required, and you signed in with one' : 'Required, and you signed in without one';
}

/** Which policies held a request and what they ask of it. */
export function policyFacts(detail: HeldOperationDetail, rule: PolicyRule): DescriptionItem[] {
  return [
    {
      term: 'Held by',
      value: <HeldBy rule={rule} />,
      hint: rule.policies.length > 1 ? 'The strictest of their rules applies.' : undefined,
    },
    { term: 'Waits at most', value: waitLabel(rule.ttlSeconds) },
    { term: 'May affect', ...growth(detail, rule) },
    { term: 'Second factor', value: secondFactor(detail, rule) },
  ];
}
