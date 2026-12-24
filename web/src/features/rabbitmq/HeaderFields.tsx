import { ActionIcon, Button, Fieldset, Stack, Text, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { randomId } from '@mantine/hooks';
import { IconPlus, IconTrash } from '@tabler/icons-react';

import { FieldRow } from '../../ui/FieldRow.tsx';

/** What an exchange routes a message by. */
export interface RoutedForm {
  routingKey: string;
  headers: { id: string; k: string; v: string }[];
}

/** The rows as the message's headers; one without a name yet is left out. */
export const headersOf = (rows: RoutedForm['headers']): Record<string, string> =>
  Object.fromEntries(rows.filter((h) => h.k.trim()).map((h) => [h.k.trim(), h.v]));

/** The headers of a message, a row each. */
export function HeaderFields<F extends RoutedForm>({ form: owner }: Readonly<{ form: UseFormReturnType<F> }>) {
  // Only the shared fields are touched here, whichever form they are part of.
  const form = owner as unknown as UseFormReturnType<RoutedForm>;
  return (
    <Fieldset legend="Headers">
      <Stack gap="xs">
        {form.values.headers.length === 0 ? (
          <Text size="sm" c="dimmed">
            No headers. A header is a named value a headers exchange can route on.
          </Text>
        ) : null}
        {form.values.headers.map((h, i) => (
          <FieldRow key={h.id}>
            <TextInput label="Name" size="xs" {...form.getInputProps(`headers.${i}.k`)} />
            <TextInput label="Value" size="xs" {...form.getInputProps(`headers.${i}.v`)} />
            <ActionIcon
              variant="subtle"
              aria-label={`Remove header ${i + 1}`}
              onClick={() => form.removeListItem('headers', i)}
            >
              <IconTrash size="1rem" aria-hidden />
            </ActionIcon>
          </FieldRow>
        ))}
        <div>
          <Button
            size="xs"
            variant="default"
            leftSection={<IconPlus size="1rem" aria-hidden />}
            onClick={() => form.insertListItem('headers', { id: randomId(), k: '', v: '' })}
          >
            Add header
          </Button>
        </div>
      </Stack>
    </Fieldset>
  );
}
