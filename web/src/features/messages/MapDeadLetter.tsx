import { useEffect, useState } from 'react';
import { Button, Group, MultiSelect, Select, Stack, Text } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useForm } from '@mantine/form';

import { ApiError } from '../../kernel/api/request.ts';
import { nameOf } from '../../kernel/api/resourceId.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { CapabilityGate } from '../../ui/CapabilityGate.tsx';
import { gateFor } from '../../ui/capabilityGate.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { notify } from '../../ui/notify.ts';
import { useDestinationOptions } from '../resources/index.ts';
import { useMapDeadLetter } from './api.ts';

/** How many topics the pickers offer at once; the operator narrows by typing. */
const TOPIC_LIMIT = 50;

const MAP = { verb: 'Map', past: 'Mapped', progressive: 'Mapping' } as const;

export interface MappingValues {
  deadLetter: string;
  origins: string[];
}

export const EMPTY_MAPPING: MappingValues = { deadLetter: '', origins: [] };

/** The only rule that spans both fields: a topic cannot be dead-lettered into itself. The message is on origins. */
function ownOrigin(values: MappingValues): string | null {
  return values.deadLetter && values.origins.includes(values.deadLetter)
    ? 'A dead-letter topic cannot be its own origin. Remove it from the origins, or choose another dead-letter topic.'
    : null;
}

/** The server's field errors, with an origin by position (`origins[2]`) put on the one field that lists them. */
function serverErrors(error: unknown): Record<string, string> {
  if (!(error instanceof ApiError)) return {};
  const fieldErrors = error.fieldErrors.map((f) => ({ ...f, field: f.field.replace(/\[\d+\]$/, '') }));
  return serverFieldErrors({ fieldErrors }, ['deadLetter', 'origins']);
}

/**
 * Names a topic a dead-letter topic and the topics whose records land on it, for a cluster whose broker does not
 * declare it (ADR-0242). Rahdar never guesses from a topic's name: a suggestion only fills this form, and nothing is
 * mapped until it is submitted. Mapping needs `dead-letter:manage`; without it the button says so beside itself.
 * `preset` fills the form again when the operator picks a suggestion or edits a mapping.
 */
export function MapDeadLetter({
  clusterId,
  preset,
}: Readonly<{ clusterId: string; preset: { values: MappingValues; at: number } | null }>) {
  const { canAnywhere, loading } = useCan();
  const map = useMapDeadLetter(clusterId);
  const [deadLetterSearch, setDeadLetterSearch] = useState('');
  const [originSearch, setOriginSearch] = useState('');
  const [debouncedDeadLetter] = useDebouncedValue(deadLetterSearch, 200);
  const [debouncedOrigin] = useDebouncedValue(originSearch, 200);
  const deadLetters = useDestinationOptions(
    clusterId,
    { q: debouncedDeadLetter || undefined, size: TOPIC_LIMIT },
    true,
  );
  const origins = useDestinationOptions(clusterId, { q: debouncedOrigin || undefined, size: TOPIC_LIMIT }, true);

  const form = useForm<MappingValues>({
    initialValues: EMPTY_MAPPING,
    validateInputOnBlur: true,
    validate: {
      deadLetter: (v) => (v ? null : 'Choose the dead-letter topic.'),
      origins: (v, values) =>
        v.length === 0 ? 'Choose at least one topic whose records land here.' : ownOrigin(values),
    },
  });
  useRevalidatePairs(form, [['deadLetter', 'origins']]);

  // A suggestion, or a mapping to edit, fills the form; the stamp makes the same one fill it again.
  useEffect(() => {
    if (preset) form.setValues(preset.values);
    // The form object is new every render; the stamp is what says the preset changed.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [preset?.at]);

  const gate = gateFor(canAnywhere('dead-letter:manage', clusterId), 'Manage dead letters', undefined, loading);
  const options = (data: typeof deadLetters.data) =>
    (data?.data ?? [])
      .filter((t, i, all) => all.findIndex((o) => o.id === t.id) === i)
      .map((t) => ({ value: t.id, label: t.name }));
  // A chosen topic stays listed when a later search no longer returns it.
  const keep = (chosen: string[], list: { value: string; label: string }[]) => [
    ...list,
    ...chosen.filter((id) => !list.some((o) => o.value === id)).map((id) => ({ value: id, label: nameOf(id) })),
  ];

  const submit = form.onSubmit((values) => {
    map.mutate(values, {
      onSuccess: () => {
        notify.succeeded({ action: MAP, subject: `dead-letter topic ${nameOf(values.deadLetter)}` });
        form.reset();
      },
      onError: (error) => form.setErrors(serverErrors(error)),
    });
  }, focusFirstInvalid(form.getInputNode));

  const unplaced = map.isError && Object.keys(serverErrors(map.error)).length === 0;

  return (
    <form noValidate onSubmit={submit} aria-label="Map a dead-letter topic">
      <Stack gap="sm">
        <Text size="sm">
          Kafka does not mark a topic as a dead-letter topic. Newer brokers declare one on a share group; for any other,
          name it here. Rahdar never guesses from a topic's name.
        </Text>
        <Group align="flex-start" grow>
          <Select
            label="Dead-letter topic"
            description="The topic that holds the records consumers could not handle."
            data={keep(form.values.deadLetter ? [form.values.deadLetter] : [], options(deadLetters.data))}
            searchable
            clearable
            nothingFoundMessage={deadLetters.isPending ? 'Looking for topics…' : 'No topic matches'}
            searchValue={deadLetterSearch}
            onSearchChange={setDeadLetterSearch}
            filter={({ options: all }) => all}
            {...form.getInputProps('deadLetter')}
            onChange={(value) => form.setFieldValue('deadLetter', value ?? '')}
            required
          />
          <MultiSelect
            label="Origin topics"
            description="The topics whose records land on it. A re-drive sends a record back to its own origin."
            data={keep(form.values.origins, options(origins.data))}
            searchable
            nothingFoundMessage={origins.isPending ? 'Looking for topics…' : 'No topic matches'}
            searchValue={originSearch}
            onSearchChange={setOriginSearch}
            filter={({ options: all }) => all}
            {...form.getInputProps('origins')}
            required
          />
        </Group>
        {unplaced ? <ErrorState error={map.error} variant="inline" next="Nothing was mapped." /> : null}
        <Group>
          <CapabilityGate verdict={gate} what="mapping a dead-letter topic">
            <Button type="submit" size="xs" loading={map.isPending} disabled={gate.kind === 'blocked'}>
              Map dead-letter topic
            </Button>
          </CapabilityGate>
        </Group>
      </Stack>
    </form>
  );
}
