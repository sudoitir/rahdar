import { useState } from 'react';
import { Button, Chip, Group, Switch, Text } from '@mantine/core';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { clockLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { HealthSummary } from '../../ui/overview/HealthSummary.tsx';
import { Section } from '../../ui/Section.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { useRunSetupReview, useSetupReview, type SetupFindingView, type SetupReviewView as Review } from './api.ts';
import { AcceptRiskDialog } from './AcceptRiskDialog.tsx';
import type { SetupReviewSearch } from './feature.ts';
import { FindingCard } from './FindingCard.tsx';
import classes from './SetupReview.module.css';
import {
  CATEGORY_LABELS,
  CATEGORY_ORDER,
  SEVERITY_FILTERS,
  SEVERITY_MEANING,
  SEVERITY_WORDS,
  plural,
} from './words.ts';

const RUN: ActionVerb = { verb: 'Run', past: 'Ran', progressive: 'Running' };

const DESCRIPTION =
  'This cluster’s HA, clustering, durability and message-safety configuration, checked against known mistakes. Read-only: one batched read per node, every 15 minutes or on demand. Nothing is changed on a broker.';

/** Why no finding is listed: the filter hides them, or nothing was found (which is not proof of a sound setup). */
function NoFindings({
  review: v,
  filtered,
  onClear,
}: Readonly<{ review: Review; filtered: boolean; onClear: () => void }>) {
  if (filtered || v.findings.length > 0) {
    return (
      <EmptyState
        kind="filtered"
        title="No findings match this filter"
        description={`${plural(v.findings.length, 'finding')} in the review. Clear the filter to see them.`}
        onClearFilters={onClear}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title="No findings"
      description={`None of the ${v.rulesInCatalogue} rules found a mistake in what the nodes reported. That is not proof of a sound setup: settings the management API does not expose, such as network-check-list, cannot be reviewed.`}
    />
  );
}

/** The nodes the review could not read, and what that means for the cluster-wide rules. */
function UnreviewedNodes({ review: v, unreviewed }: Readonly<{ review: Review; unreviewed: Review['nodes'] }>) {
  return (
    <Section
      title={`${plural(unreviewed.length, 'node')} not reviewed`}
      description={
        v.clusterEvaluated
          ? 'Cluster-wide rules still ran: every live node answered.'
          : 'Cluster-wide rules — quorum, version skew — were not evaluated, because a live node did not answer. Its earlier findings are kept and marked as not re-checked.'
      }
    >
      <DescriptionList
        label="Nodes that were not reviewed"
        items={unreviewed.map((n) => ({ term: n.nodeName, value: n.reason ?? 'no reason recorded' }))}
      />
    </Section>
  );
}

/** The verdict of the review in words: the open findings by severity, never a claim the cluster is sound. */
function verdictWords(v: Review): string {
  const parts = [
    v.open.critical > 0 ? `${v.open.critical} critical` : null,
    v.open.warning > 0 ? plural(v.open.warning, 'warning') : null,
    v.open.info > 0 ? `${v.open.info} info` : null,
  ].filter((part): part is string => part !== null);
  return parts.length === 0 ? 'No open findings' : `${parts.join(', ')} open`;
}

/** What the review covered and when, so "nothing found" is read against how much was looked at. */
function ReviewSummary({ review: v }: Readonly<{ review: Review }>) {
  const tone = v.open.critical > 0 ? 'danger' : v.open.warning > 0 ? 'warning' : 'neutral';
  const notes = [
    v.notice,
    v.clusterEvaluated ? null : 'Cluster-wide rules were not evaluated, because a live node did not answer.',
    v.accepted > 0 ? `${plural(v.accepted, 'finding')} accepted as a known risk.` : null,
  ].filter((note): note is string => Boolean(note));
  return (
    <HealthSummary
      title="Review"
      verdict={verdictWords(v)}
      tone={tone}
      facts={[
        `reviewed ${clockLabel(v.reviewedAt)}`,
        `${v.nodesReviewed} of ${plural(v.nodesTotal, 'node')} read`,
        `${v.rulesInCatalogue} rules checked`,
      ]}
      notes={notes}
    />
  );
}

/**
 * A cluster's setup review (cluster-setup-review spec, ADR-0106): what is known to go wrong
 * with this configuration, worst first, each with the evidence per node and the fix.
 *
 * Honest about coverage: a node that did not answer is named, a finding it could not
 * re-check is marked, and "nothing found" says how many rules were checked, never that the
 * cluster is healthy. Filters live in the URL, so a review can be shared as it is seen.
 */
export function SetupReviewView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as SetupReviewSearch;
  const navigate = useNavigate();
  // Absolute timestamps here read the display zone from module state, so this
  // subscribes the view to a zone change (`app/timezone.ts`).
  useDisplayZone();
  const review = useSetupReview(clusterId);
  const run = useRunSetupReview(clusterId);
  const { can, loading: grantsLoading } = useCan();
  const canAccept = grantsLoading || can('alert:write', clusterId);
  const [accepting, setAccepting] = useState<SetupFindingView | null>(null);
  // The rows the operator opened or closed, by finding; a row nobody touched follows its default.
  const [toggled, setToggled] = useState<ReadonlyMap<string, boolean>>(new Map());

  const setSearch = (next: Partial<SetupReviewSearch>) =>
    navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...next }) });

  const subject = 'the setup review';
  const runNow = () =>
    run.mutate(undefined, {
      // Too soon after the last review the server answers with it and a notice: nothing ran.
      onSuccess: (v) =>
        v.notice
          ? notify.failed({ action: RUN, subject, cause: v.notice, next: 'The last review is shown.' })
          : notify.succeeded({ action: RUN, subject }),
      onError: (e) =>
        notify.settle(e, {
          action: RUN,
          subject,
          cause: e.message,
          next: 'Nothing was changed on a broker. Try again.',
        }),
    });

  const header = (
    <PageHeader
      title="Setup review"
      description={DESCRIPTION}
      actions={
        <Button onClick={runNow} loading={run.isPending} variant="default">
          Review now
        </Button>
      }
    />
  );

  if (review.isPending) {
    return (
      <Page>
        {header}
        <LoadingState label="Loading the review" blockSize="16rem" />
      </Page>
    );
  }
  if (review.isError) {
    return (
      <Page>
        {header}
        <ErrorState error={review.error} onRetry={() => void review.refetch()} />
      </Page>
    );
  }

  const v = review.data;
  if (!v.reviewedAt) {
    return (
      <Page>
        {header}
        <EmptyState
          kind="empty"
          title="Not reviewed yet"
          description={`Rahdar reviews every cluster shortly after it starts and then every 15 minutes, checking ${v.rulesInCatalogue} rules — among them a single replication pair that cannot win a quorum vote, redistribution left disabled, a connector advertising localhost, and a missing dead-letter address. Run it now to see this cluster’s result.`}
        />
      </Page>
    );
  }

  const acceptedActive = (f: SetupFindingView) => Boolean(f.acceptance?.active);
  const bySeverity = v.findings.filter((f) => !search.severity || f.severity === search.severity);
  const open = bySeverity.filter((f) => !acceptedActive(f));
  const acceptedList = search.accepted === 'hide' ? [] : bySeverity.filter(acceptedActive);
  const unreviewed = v.nodes.filter((n) => !n.reviewed);
  const filtered = Boolean(search.severity) || search.accepted === 'hide';
  const byCategory = CATEGORY_ORDER.map((c) => ({ category: c, items: open.filter((f) => f.category === c) })).filter(
    (g) => g.items.length > 0,
  );
  // The one finding of a review opens by itself when it is critical: there is nothing else to choose from.
  const onlyCritical = open.length === 1 && acceptedList.length === 0 && open[0].severity === 'CRITICAL';
  const card = (f: SetupFindingView) => {
    const key = `${f.code}|${f.subject}`;
    const open = toggled.get(key) ?? onlyCritical;
    return (
      <FindingCard
        key={key}
        finding={f}
        clusterId={clusterId}
        canAccept={canAccept}
        onAccept={() => setAccepting(f)}
        open={open}
        onToggle={() => setToggled((was) => new Map(was).set(key, !open))}
      />
    );
  };

  return (
    <Page>
      {header}

      <ReviewSummary review={v} />

      {unreviewed.length > 0 ? <UnreviewedNodes review={v} unreviewed={unreviewed} /> : null}

      <Toolbar
        label="Review filters"
        start={
          <>
            <Chip.Group
              value={search.severity ?? 'ALL'}
              onChange={(value) =>
                setSearch({ severity: value === 'ALL' ? undefined : (value as SetupReviewSearch['severity']) })
              }
            >
              <Group gap="xs" role="radiogroup" aria-label="Severity">
                <Chip value="ALL" size="xs">
                  All
                </Chip>
                {SEVERITY_FILTERS.map((s) => (
                  <Chip key={s} value={s} size="xs">
                    {SEVERITY_WORDS[s]}
                  </Chip>
                ))}
              </Group>
            </Chip.Group>
            <Switch
              size="xs"
              label="Hide accepted risks"
              checked={search.accepted === 'hide'}
              onChange={(e) => setSearch({ accepted: e.currentTarget.checked ? 'hide' : undefined })}
            />
          </>
        }
      />
      {canAccept ? null : (
        <Text size="sm">
          Accepting a risk silences its alert, so it needs the alert:write permission on this cluster.
        </Text>
      )}

      {open.length === 0 && acceptedList.length === 0 ? (
        <NoFindings
          review={v}
          filtered={filtered}
          onClear={() => setSearch({ severity: undefined, accepted: undefined })}
        />
      ) : (
        <>
          {byCategory.map((group) => (
            <Section
              key={group.category}
              title={`${CATEGORY_LABELS[group.category] ?? group.category} (${group.items.length})`}
            >
              <div className={classes.findings}>{group.items.map(card)}</div>
            </Section>
          ))}
          {acceptedList.length > 0 ? (
            <Section title={`Accepted as known risks (${acceptedList.length})`}>
              <div className={classes.findings}>{acceptedList.map(card)}</div>
            </Section>
          ) : null}
        </>
      )}

      <dl className={classes.legend} aria-label="What each severity means">
        {SEVERITY_FILTERS.map((s) => (
          <div key={s}>
            <dt>{SEVERITY_WORDS[s]}</dt>
            <dd>{SEVERITY_MEANING[s]}</dd>
          </div>
        ))}
      </dl>

      {v.notAssessed.length > 0 ? (
        <details>
          <summary>
            <Text span size="sm">
              {plural(v.notAssessed.length, 'rule group')} not assessed
            </Text>
          </summary>
          <DescriptionList
            label="Rule groups not assessed"
            items={v.notAssessed.map((n) => ({
              term: `${n.subjectLabel} — ${n.code === '*' ? 'all rules' : n.code}`,
              value: n.reason ?? 'no reason recorded',
            }))}
          />
        </details>
      ) : null}

      <AcceptRiskDialog clusterId={clusterId} finding={accepting} onClose={() => setAccepting(null)} />
    </Page>
  );
}
