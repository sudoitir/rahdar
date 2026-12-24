import { useId, useMemo, useRef, useState } from 'react';
import { Button, Group, SegmentedControl } from '@mantine/core';
import { IconEyeOff, IconLinkOff, IconPencil } from '@tabler/icons-react';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { DataTable } from '../../ui/table/index.ts';
import { ClusterListGaps, ShortListEmpty } from '../clusters/index.ts';
import {
  useDeadLetterMappings,
  useDeadLetters,
  useExcludeDeadLetter,
  useUnmapDeadLetter,
  type DeadLetterDestination,
} from './api.ts';
import { DisclosureSection } from './DisclosureSection.tsx';
import { ExcludedTopics } from './ExcludedTopics.tsx';
import { kafkaDeadLetterColumns } from './kafkaDeadLetterColumns.tsx';
import { MapDeadLetter, type MappingPreset } from './MapDeadLetter.tsx';
import { ManageNoticeContext } from './manageNotice.ts';
import { NamingRules } from './NamingRules.tsx';
import { focusHeading, revealSection } from './revealSection.ts';
import { formatNumber } from '../../ui/number.ts';

const UNMAP = { verb: 'Remove', past: 'Removed', progressive: 'Removing' } as const;
const EXCLUDE = { verb: 'Exclude', past: 'Excluded', progressive: 'Excluding' } as const;

type Source = 'all' | 'broker' | 'operator' | 'rule';

/** The "Named by" values, and the row source each stands for: a naming rule's rows are source convention. */
const SOURCE_OF: Readonly<Record<Exclude<Source, 'all'>, DeadLetterDestination['source']>> = {
  broker: 'broker',
  operator: 'operator',
  rule: 'convention',
};

const rowKey = (d: DeadLetterDestination) => d.id;

/** Why the grid has no rows when the view was read: what lists a topic here, and the two ways to add one. */
function NoDeadLetters({
  enabledRules,
  excluded,
  onReview,
  onAdd,
}: Readonly<{ enabledRules: number | null; excluded: number; onReview: () => void; onAdd: () => void }>) {
  return (
    <EmptyState
      kind="empty"
      title="No dead-letter topic found"
      description={
        <>
          Topics are listed when a share group declares them, one of the {enabledRules ?? 'enabled'} enabled naming
          rules matches, or you add them.
          {excluded > 0
            ? ` ${excluded === 1 ? 'One topic a rule matches is' : `${formatNumber(excluded)} topics rules match are`} excluded: see Excluded topics below.`
            : ''}
        </>
      }
      action={
        <Group gap="sm">
          <Button variant="default" size="xs" onClick={onReview}>
            Review naming rules
          </Button>
          <Button variant="default" size="xs" onClick={onAdd}>
            Add a dead-letter topic
          </Button>
        </Group>
      }
    />
  );
}

/**
 * The dead-letter view of a Kafka cluster (ADR-0242, ADR-0273). A dead-letter topic is a log, so a row is a topic rather
 * than a subscription: who named it (the broker, an operator, or a naming rule that its records' headers may have
 * confirmed), the topics whose records land on it, how many it holds and how far a re-drive has gone. Re-drive and Copy
 * sit on each row and records are never removed. Below the grid: the topics an operator excluded, the form that adds
 * any topic, and the naming rules.
 */
export function DeadLettersKafka({ clusterId }: Readonly<{ clusterId: string }>) {
  const host = useActionHost();
  const { canAnywhere, loading } = useCan();
  const search = useSearch({ strict: false }) as { source?: string };
  const navigate = useNavigate();
  const dlq = useDeadLetters(clusterId);
  const mappings = useDeadLetterMappings(clusterId);
  const unmap = useUnmapDeadLetter(clusterId);
  const exclude = useExcludeDeadLetter(clusterId);
  const columns = useMemo(() => kafkaDeadLetterColumns(clusterId), [clusterId]);
  const [preset, setPreset] = useState<MappingPreset | null>(null);
  const [removing, setRemoving] = useState<DeadLetterDestination | null>(null);
  const [excluding, setExcluding] = useState<DeadLetterDestination | null>(null);
  const [excludedFocus, setExcludedFocus] = useState(0);
  const [addOpen, setAddOpen] = useState(false);
  const [rulesOpen, setRulesOpen] = useState(false);
  const noticeId = useId();
  const addSection = useRef<HTMLElement>(null);
  const rulesSection = useRef<HTMLElement>(null);

  const manage = permissionGate(canAnywhere('dead-letter:manage', clusterId), 'Manage dead letters', { loading });
  const source: Source =
    search.source === 'broker' || search.source === 'operator' || search.source === 'rule' ? search.source : 'all';
  const setSource = (value: string) =>
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, source: value === 'all' ? undefined : value }),
    });

  const all = dlq.data?.destinations ?? [];
  const rows = source === 'all' ? all : all.filter((d) => d.source === SOURCE_OF[source]);
  const gaps = dlq.data?.gaps ?? [];
  const naming = dlq.data?.naming ?? null;
  const unavailable = dlq.data?.settingsAvailable === false;

  const fill = (next: Omit<MappingPreset, 'at'>) => {
    setAddOpen(true);
    setPreset((previous) => ({ ...next, at: (previous?.at ?? 0) + 1 }));
    revealSection(addSection.current);
  };
  const mapAsOperator = (d: DeadLetterDestination) =>
    fill({
      values: {
        deadLetter: d.id,
        origins: d.origins.length === 0 && d.nameOrigin ? [d.nameOrigin] : d.origins,
      },
      mode: 'add',
      focus: 'origins',
    });

  const remove = () => {
    if (!removing?.mappingId || unmap.isPending) return;
    const subject = `the mapping of ${removing.name}`;
    const pendingId = notify.pending({ action: UNMAP, subject });
    unmap.mutate(removing.mappingId, {
      onSuccess: () => notify.succeeded({ action: UNMAP, subject, pendingId }),
      onError: (error) =>
        notify.settle(error, {
          action: UNMAP,
          subject,
          pendingId,
          cause: error.message,
          next: 'The mapping is as listed; the topic was not touched.',
        }),
      onSettled: () => setRemoving(null),
    });
  };

  const confirmExclude = () => {
    if (!excluding || exclude.isPending) return;
    const subject = `topic ${excluding.name}`;
    const pendingId = notify.pending({ action: EXCLUDE, subject });
    exclude.mutate(excluding.id, {
      onSuccess: () => {
        notify.succeeded({ action: EXCLUDE, subject, pendingId });
        setExcludedFocus((n) => n + 1);
      },
      onError: (error) =>
        notify.settle(error, {
          action: EXCLUDE,
          subject,
          pendingId,
          cause: error.message,
          next: 'The topic is still listed; nothing changed.',
        }),
      onSettled: () => setExcluding(null),
    });
  };

  let notice = null;
  if (unavailable) {
    notice = (
      <Notice tone="warning" title="Unavailable">
        This cluster's dead-letter topics and topic list have not been read yet. The next try is within a minute.
      </Notice>
    );
  } else if (naming && !naming.topicNamesListed) {
    notice = (
      <Notice tone="neutral" title="Not checked yet">
        This cluster's topics have not been listed yet
        {naming.topicNamesFailure ? `, because: ${naming.topicNamesFailure}` : ''}. Topics named like dead-letter topics
        are not shown until then.
      </Notice>
    );
  }

  const showAll = () => setSource('all');
  let empty = null;
  if (!unavailable && gaps.length > 0) {
    empty = (
      <ShortListEmpty
        gaps={gaps}
        nouns="dead-letter topics"
        title={source === 'all' ? undefined : 'No dead-letter topic is named this way'}
        onClearFilters={source === 'all' ? undefined : showAll}
      />
    );
  } else if (!unavailable) {
    empty =
      source === 'all' ? (
        <NoDeadLetters
          enabledRules={naming?.enabledRules ?? null}
          excluded={naming?.excluded ?? 0}
          onReview={() => {
            setRulesOpen(true);
            revealSection(rulesSection.current);
            focusHeading(rulesSection.current);
          }}
          onAdd={() => fill({ mode: 'add', focus: 'deadLetter' })}
        />
      ) : (
        <EmptyState kind="filtered" title="No dead-letter topic is named this way" onClearFilters={showAll} />
      );
  }

  // Said once for the page: every change here needs the same permission, so a dozen "Why?" would say it a dozen times.
  const readOnly = manage.kind === 'blocked';

  return (
    <ManageNoticeContext.Provider value={readOnly ? noticeId : null}>
      <Page>
        <PageHeader
          title="Dead letters"
          description="Records consumers could not handle. A re-drive or a copy never removes them."
        />

        {notice}
        <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={dlq.isSuccess && all.length === 0} />

        <DataTable
          label="Dead-letter topics"
          storageKey="dead-letters.kafka"
          height={{ maxRows: 12 }}
          columns={columns}
          data={rows}
          rowKey={rowKey}
          loading={dlq.isPending}
          error={dlq.isError ? <ErrorState error={dlq.error} onRetry={() => void dlq.refetch()} /> : undefined}
          toolbar={{
            start: (
              <SegmentedControl
                size="xs"
                aria-label="Named by"
                value={source}
                onChange={setSource}
                data={[
                  { value: 'all', label: 'All' },
                  { value: 'broker', label: 'Broker' },
                  { value: 'operator', label: 'Operator' },
                  { value: 'rule', label: 'Naming rule' },
                ]}
              />
            ),
          }}
          rowMenu={{
            label: (d) => `dead-letter topic ${d.name}`,
            render: (d) =>
              d.source === 'operator' && d.mappingId ? (
                <>
                  <ActionMenuItem
                    label="Edit origins"
                    icon={<IconPencil size="1rem" aria-hidden />}
                    verdict={manage}
                    onExplain={(verdict) => host.explain(verdict, 'editing this topic’s origins')}
                    onSelect={() =>
                      fill({ values: { deadLetter: d.id, origins: d.origins }, mode: 'edit', focus: 'origins' })
                    }
                  />
                  <ActionMenuItem
                    label="Remove mapping"
                    icon={<IconLinkOff size="1rem" aria-hidden />}
                    verdict={manage}
                    onExplain={(verdict) => host.explain(verdict, 'removing this mapping')}
                    onSelect={() => setRemoving(d)}
                  />
                </>
              ) : (
                <>
                  <ActionMenuItem
                    label="Map as an operator"
                    icon={<IconPencil size="1rem" aria-hidden />}
                    verdict={manage}
                    onExplain={(verdict) => host.explain(verdict, 'mapping this topic')}
                    onSelect={() => mapAsOperator(d)}
                  />
                  <ActionMenuItem
                    label="Exclude from dead letters…"
                    icon={<IconEyeOff size="1rem" aria-hidden />}
                    verdict={manage}
                    onExplain={(verdict) => host.explain(verdict, 'excluding this topic')}
                    onSelect={() => setExcluding(d)}
                  />
                </>
              ),
          }}
          empty={empty}
        />

        <ExcludedTopics clusterId={clusterId} count={naming?.excluded ?? 0} focusAt={excludedFocus} />

        <DisclosureSection
          title="Add a dead-letter topic"
          summary="Any topic, whatever its name"
          open={addOpen}
          onOpenChange={setAddOpen}
          sectionRef={addSection}
          description="Origins are optional. Without them, a re-drive uses the topic in each record's headers and leaves records without one in place."
        >
          <MapDeadLetter clusterId={clusterId} preset={preset} />
          {mappings.isError ? (
            <ErrorState error={mappings.error} variant="inline" onRetry={() => void mappings.refetch()} />
          ) : null}
        </DisclosureSection>

        <NamingRules
          clusterId={clusterId}
          sectionRef={rulesSection}
          topicNamesListed={naming?.topicNamesListed ?? true}
          open={rulesOpen}
          onOpenChange={setRulesOpen}
        />

        {/* Under the sections whose controls it explains, and last on the page: the grants arrive after the first paint,
          and a notice inserted above the topics would push them down. */}
        {readOnly ? (
          <div id={noticeId}>
            <Notice tone="neutral" title="View only">
              To add, map or exclude topics or change naming rules, ask an administrator for Manage dead letters on this
              cluster.
            </Notice>
          </div>
        ) : null}

        <ConfirmDialog
          opened={removing !== null}
          onClose={() => setRemoving(null)}
          title="Remove this mapping?"
          consequence={
            removing ? (
              <>
                {removing.name} loses its mapping. It stays listed only if the broker declares it or a naming rule
                matches it. The topic and its records are not touched.
              </>
            ) : null
          }
          confirmLabel="Remove mapping"
          pending={unmap.isPending}
          onConfirm={remove}
        />

        <ConfirmDialog
          opened={excluding !== null}
          onClose={() => setExcluding(null)}
          title={`Exclude ${excluding?.name ?? 'this topic'} from dead letters?`}
          consequence={
            excluding ? (
              <>
                {excluding.name} stops being listed here, even if a naming rule matches it later. The topic and its
                records are not touched. To undo this, use Include again under Excluded topics.
                {excluding.source === 'broker' ? ' The broker still declares it; this only hides it here.' : ''}
              </>
            ) : null
          }
          confirmLabel="Exclude topic"
          pending={exclude.isPending}
          onConfirm={confirmExclude}
        />
      </Page>
    </ManageNoticeContext.Provider>
  );
}
