import { Button, Group, Modal, NumberInput, Radio, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { formatNumber } from '../../ui/number.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useQuietMark, type SubscriptionView } from './api.ts';
import { answerOf, suggestedLimit, type Answer } from './quietMark.ts';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

interface FormState {
  answer: Answer;
  quietUpTo: number | string;
  note: string;
}

/** What it means that nobody consumes this subscription: fine up to a limit, never fine, or what the settings say. */
export function QuietMarkDialog({
  clusterId,
  subscription: s,
  opened,
  onClose,
}: Readonly<{ clusterId: string; subscription: SubscriptionView; opened: boolean; onClose: () => void }>) {
  const mark = s.quietMark ?? null;
  // Only these brokers name their dead-letter and expiry queues; elsewhere no mark means that consumers are expected.
  const named = !s.kind.startsWith('kafka.') && !s.kind.startsWith('rabbitmq.');
  const save = useQuietMark(clusterId, s.id);
  const form = useForm<FormState>({
    initialValues: {
      answer: answerOf(mark),
      quietUpTo: mark?.quietUpTo || suggestedLimit(s.backlog.value),
      note: mark?.note ?? '',
    },
    validateInputOnBlur: true,
    validate: {
      quietUpTo: (value, { answer }) =>
        answer === 'limit' && !(Number(value) >= 1) ? 'Enter how many messages may wait, 1 or more.' : null,
    },
  });
  const { answer } = form.values;

  const close = () => {
    save.reset();
    onClose();
  };
  const submit = form.onSubmit(({ quietUpTo, note }) => {
    const unmarked = answer === 'settings' || (answer === 'never' && !named);
    // Nothing to take away: it is judged that way already.
    if (unmarked && !mark) return close();
    save.mutate(
      unmarked ? null : { quietUpTo: answer === 'never' ? 0 : Number(quietUpTo), note: note.trim() || null },
      {
        onSuccess: () => {
          const subject = `the no-consumers rule of ${s.name}`;
          notify.undoable({
            message: `Saved ${subject}`,
            subject,
            onUndo: () => save.mutateAsync(mark ? { quietUpTo: mark.quietUpTo, note: mark.note } : null),
          });
          close();
        },
        onError: (error) => {
          if (heldOf(error)) {
            notify.settle(error, { action: SAVE, subject: s.name, cause: error.message, next: '', onHeld: close });
            return;
          }
          form.setErrors(serverFieldErrors(error, ['quietUpTo', 'note']));
        },
      },
    );
  }, focusFirstInvalid(form.getInputNode));

  return (
    <Modal opened={opened} onClose={close} title={`When nobody consumes ${s.name}`}>
      <form noValidate onSubmit={submit}>
        <Stack gap="lg">
          <Radio.Group label="With no consumers attached, this is" {...form.getInputProps('answer')}>
            <Stack gap="md" mt="sm">
              <Stack gap="xs">
                <Radio value="limit" label="Fine, up to a limit" />
                {answer === 'limit' ? (
                  <NumberInput
                    aria-label="Messages that may wait"
                    ms="xl"
                    maw="16rem"
                    allowDecimal={false}
                    allowNegative={false}
                    thousandSeparator=","
                    suffix=" messages"
                    description={s.backlog.value == null ? undefined : `${formatNumber(s.backlog.value)} waiting now`}
                    inputWrapperOrder={['input', 'description', 'error']}
                    {...form.getInputProps('quietUpTo')}
                  />
                ) : null}
              </Stack>
              <Radio value="never" label="Always a problem" />
              {named ? (
                <Radio
                  value="settings"
                  label="As the broker's settings say"
                  description="Only its dead-letter and expiry queues may rest."
                />
              ) : null}
            </Stack>
          </Radio.Group>

          {answer === 'settings' || (answer === 'never' && !named) ? null : (
            <TextInput label="Note" placeholder="Why, for whoever looks next" {...form.getInputProps('note')} />
          )}

          <div aria-live="polite">{save.isError ? <ErrorState error={save.error} variant="inline" /> : null}</div>

          <Group justify="space-between">
            <Text size="xs" c="dimmed">
              {mark ? `Last set by ${mark.by}` : ''}
            </Text>
            <Group gap="sm">
              <Button variant="default" size="xs" onClick={close}>
                Cancel
              </Button>
              <Button type="submit" size="xs" loading={save.isPending}>
                Save
              </Button>
            </Group>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
