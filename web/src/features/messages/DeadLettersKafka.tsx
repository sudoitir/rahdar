import { useMemo, useState } from 'react';
import { Button, Group, Stack, Text } from '@mantine/core';
import { IconLinkOff, IconPencil } from '@tabler/icons-react';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { nameOf } from '../../kernel/api/resourceId.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { notify } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import {
  useDeadLetterMappings,
  useDeadLetters,
  useDeadLetterSuggestions,
  useUnmapDeadLetter,
  type DeadLetterDestination,
  type DeadLetterSuggestion,
} from './api.ts';
import { kafkaDeadLetterColumns } from './kafkaDeadLetterColumns.tsx';
import { originWords } from './kafkaDeadLetterWords.ts';
import { MapDeadLetter, type MappingValues } from './MapDeadLetter.tsx';

const UNMAP = { verb: 'Remove', past: 'Removed', progressive: 'Removing' } as const;

const rowKey = (d: DeadLetterDestination) => d.id;

/** Why the grid has no rows: nothing is declared or mapped, and the way to make one. */
function NoDeadLetters() {
  return (
    <EmptyState
      kind="empty"
      title="No dead-letter topic is known"
      description={
        <>
          Kafka does not mark a topic as a dead-letter topic. A recent broker declares one on a share group, and Rahdar
          lists it here; for any other, map the topic below, with the topics whose records land on it. Rahdar never
          guesses from a topic's name.
        </>
      }
    />
  );
}

/** What the names of the cluster's topics suggest: each is only a suggestion, and nothing is mapped until it is confirmed. */
function Suggestions({
  items,
  onUse,
}: Readonly<{ items: DeadLetterSuggestion[]; onUse: (suggestion: DeadLetterSuggestion) => void }>) {
  if (items.length === 0) return null;
  return (
    <Section title="Suggested from topic names" headingLevel={3}>
      <Stack gap="xs">
        <Text size="sm">
          These topics are named like dead-letter topics. Rahdar does not list them above until you map them.
        </Text>
        {items.map((s) => (
          <Group key={s.deadLetter} gap="sm" wrap="nowrap" justify="space-between">
            <Text size="sm">
              <strong>{nameOf(s.deadLetter)}</strong> for {s.origins.map(nameOf).join(', ')} (matches {s.pattern})
            </Text>
            <Button
              size="compact-xs"
              variant="default"
              aria-label={`Use the suggestion ${nameOf(s.deadLetter)}`}
              onClick={() => onUse(s)}
            >
              Use this
            </Button>
          </Group>
        ))}
      </Stack>
    </Section>
  );
}

/**
 * The dead-letter view of a Kafka cluster (ADR-0242). A dead-letter topic is a log, so a row is a topic rather than a
 * subscription: who named it (the broker, or an operator's mapping), the topics whose records land on it, how many it
 * holds and how far a re-drive has gone. Re-drive and Copy sit on each row and records are never removed. A cluster
 * whose broker declares none is mapped by hand, in the form below the table.
 */
export function DeadLettersKafka({ clusterId }: Readonly<{ clusterId: string }>) {
  const host = useActionHost();
  const { canAnywhere, loading } = useCan();
  const dlq = useDeadLetters(clusterId);
  const mappings = useDeadLetterMappings(clusterId);
  const suggestions = useDeadLetterSuggestions(clusterId);
  const unmap = useUnmapDeadLetter(clusterId);
  const columns = useMemo(() => kafkaDeadLetterColumns(clusterId), [clusterId]);
  const [preset, setPreset] = useState<{ values: MappingValues; at: number } | null>(null);
  const [removing, setRemoving] = useState<DeadLetterDestination | null>(null);

  const manage = permissionGate(canAnywhere('dead-letter:manage', clusterId), 'Manage dead letters', { loading });
  const fill = (values: MappingValues) => setPreset((previous) => ({ values, at: (previous?.at ?? 0) + 1 }));
  const known = new Set((dlq.data?.destinations ?? []).map((d) => d.id));
  const unconfirmed = (suggestions.data ?? []).filter((s) => !known.has(s.deadLetter));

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

  return (
    <Page fill>
      <PageHeader
        title="Dead letters"
        description="Topics that hold the records consumers could not handle, named by the broker or mapped by an operator. Records are never removed from them: a re-drive and a copy only write."
      />

      <DataTable
        label="Dead-letter topics"
        storageKey="dead-letters.kafka"
        height="fill"
        columns={columns}
        data={dlq.data?.destinations ?? []}
        rowKey={rowKey}
        loading={dlq.isPending}
        error={dlq.isError ? <ErrorState error={dlq.error} onRetry={() => void dlq.refetch()} /> : undefined}
        rowMenu={{
          label: (d) => `dead-letter topic ${d.name}`,
          render: (d) =>
            d.source === 'operator' && d.mappingId ? (
              <>
                <ActionMenuItem
                  label="Edit mapping"
                  icon={<IconPencil size="1rem" aria-hidden />}
                  verdict={manage}
                  onExplain={(verdict) => host.explain(verdict, 'editing this mapping')}
                  onSelect={() => fill({ deadLetter: d.id, origins: d.origins })}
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
              <ActionMenuItem
                label="Map as an operator"
                icon={<IconPencil size="1rem" aria-hidden />}
                verdict={manage}
                onExplain={(verdict) => host.explain(verdict, 'mapping this topic')}
                onSelect={() => fill({ deadLetter: d.id, origins: d.origins })}
              />
            ),
        }}
        empty={<NoDeadLetters />}
      />

      <Section title="Map a dead-letter topic">
        <MapDeadLetter clusterId={clusterId} preset={preset} />
        {mappings.isError ? (
          <ErrorState error={mappings.error} variant="inline" onRetry={() => void mappings.refetch()} />
        ) : null}
        <Suggestions items={unconfirmed} onUse={(s) => fill({ deadLetter: s.deadLetter, origins: s.origins })} />
      </Section>

      <ConfirmDialog
        opened={removing !== null}
        onClose={() => setRemoving(null)}
        title="Remove this mapping?"
        consequence={
          removing ? (
            <>
              {removing.name} stops being listed as a dead-letter topic for {originWords(removing)}. The topic and its
              records are not touched, and you can map it again.
            </>
          ) : null
        }
        confirmLabel="Remove mapping"
        pending={unmap.isPending}
        onConfirm={remove}
      />
    </Page>
  );
}
