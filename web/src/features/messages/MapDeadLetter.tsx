import { useEffect, useRef, useState } from 'react';
import { Button, Group, MultiSelect, Select, Stack } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useForm } from '@mantine/form';

import { ApiError } from '../../kernel/api/request.ts';
import { nameOf } from '../../kernel/api/resourceId.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { permissionGate } from '../../ui/permissionGate.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { heldOf } from '../../ui/held.ts';
import { notify } from '../../ui/notify.ts';
import { useDestinationOptions } from '../resources/index.ts';
import { useMapDeadLetter } from './api.ts';
import { ManageGate } from './ManageGate.tsx';

/** How many topics the pickers offer at once; the operator narrows by typing. */
const TOPIC_LIMIT = 50;

const ADD = { verb: 'Add', past: 'Added', progressive: 'Adding' } as const;
const SAVE = { verb: 'Save', past: 'Saved', progressive: 'Saving' } as const;

export interface MappingValues {
  deadLetter: string;
  origins: string[];
}

const EMPTY_MAPPING: MappingValues = { deadLetter: '', origins: [] };

/**
 * What asks the form to change: fill it (`values`; "Edit origins" says it is a save of an existing mapping) and where
 * focus goes. The stamp makes the same request act again.
 */
export interface MappingPreset {
  values?: MappingValues;
  mode: 'add' | 'edit';
  focus: 'deadLetter' | 'origins';
  at: number;
}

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
 * Adds any topic as a dead-letter topic, whatever its name (ADR-0242, ADR-0273). Origins are optional: without them a
 * re-drive reads each record's headers. Adding needs `dead-letter:manage`; without it the button says so beside itself.
 * `preset` fills the form and moves focus when the operator maps a listed topic or edits a mapping's origins.
 */
export function MapDeadLetter({ clusterId, preset }: Readonly<{ clusterId: string; preset: MappingPreset | null }>) {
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
      origins: (_, values) => ownOrigin(values),
    },
  });
  useRevalidatePairs(form, [['deadLetter', 'origins']]);

  const [mode, setMode] = useState<'add' | 'edit'>('add');
  const pendingFocus = useRef<'deadLetter' | 'origins' | null>(null);

  // A topic to map, or a mapping to edit, fills the form; the stamp makes the same one fill it again.
  useEffect(() => {
    if (!preset) return;
    if (preset.values) form.setValues(preset.values);
    setMode(preset.mode);
    pendingFocus.current = preset.focus;
    // The form object is new every render; the stamp is what says the preset changed.
    // oxlint-disable-next-line react-hooks/exhaustive-deps
  }, [preset?.at]);

  // Focus follows the fill, once the values are in the inputs. The section was scrolled to; focus must not scroll again.
  // A section that was closed is still opening: the field takes focus on the first frame it is shown.
  useEffect(() => {
    const field = pendingFocus.current;
    if (!field) return;
    pendingFocus.current = null;
    let frame = 0;
    let tries = 0;
    const attempt = () => {
      const node = form.getInputNode(field);
      node?.focus({ preventScroll: true });
      if (node && document.activeElement !== node && tries++ < 30) frame = requestAnimationFrame(attempt);
    };
    attempt();
    return () => cancelAnimationFrame(frame);
  });

  const gate = permissionGate(canAnywhere('dead-letter:manage', clusterId), 'Manage dead letters', { loading });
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
    const action = mode === 'edit' ? SAVE : ADD;
    const subject = `dead-letter topic ${nameOf(values.deadLetter)}`;
    const clear = () => {
      form.reset();
      // A searchable picker shows its search text, not its value: left as it was, it would show the topic just added.
      setDeadLetterSearch('');
      setOriginSearch('');
      setMode('add');
    };
    map.mutate(values, {
      onSuccess: () => {
        notify.succeeded({ action, subject });
        clear();
      },
      onError: (error) => {
        if (heldOf(error)) notify.settle(error, { action, subject, cause: error.message, next: '', onHeld: clear });
        else form.setErrors(serverErrors(error));
      },
    });
  }, focusFirstInvalid(form.getInputNode));

  const unplaced = map.isError && !heldOf(map.error) && Object.keys(serverErrors(map.error)).length === 0;

  return (
    <form noValidate onSubmit={submit} aria-label="Add a dead-letter topic">
      <Stack gap="sm">
        <FieldRow>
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
            description="Optional. The topics whose records land on it. With exactly one, a record without an origin header goes back to it."
            data={keep(form.values.origins, options(origins.data))}
            searchable
            nothingFoundMessage={origins.isPending ? 'Looking for topics…' : 'No topic matches'}
            searchValue={originSearch}
            onSearchChange={setOriginSearch}
            filter={({ options: all }) => all}
            {...form.getInputProps('origins')}
          />
        </FieldRow>
        {unplaced ? <ErrorState error={map.error} variant="inline" next="Nothing was added." /> : null}
        <Group gap="sm">
          <ManageGate verdict={gate} what="adding a dead-letter topic">
            <Button type="submit" size="xs" loading={map.isPending} disabled={gate.kind === 'blocked'}>
              {mode === 'edit' ? 'Save origins' : 'Add dead-letter topic'}
            </Button>
          </ManageGate>
        </Group>
      </Stack>
    </form>
  );
}
