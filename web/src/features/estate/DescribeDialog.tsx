import { Button, Group, Modal, Stack, TagsInput, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useDescribe, type CatalogItem } from './api.ts';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

const isWebAddress = (value: string) => {
  try {
    return ['http:', 'https:'].includes(new URL(value).protocol);
  } catch {
    return false;
  }
};

/** What a topic, queue or group is for. It opens on what the page showed, so a later change by someone else is noticed. */
export function DescribeDialog({
  item,
  where,
  tags,
  onClose,
}: Readonly<{
  item: CatalogItem;
  /** What tells it from another of its name. */
  where?: string;
  /** Those in use, to choose from. */
  tags: readonly string[];
  onClose: () => void;
}>) {
  const save = useDescribe(item);
  const form = useForm({
    initialValues: {
      text: item.description.text ?? '',
      link: item.description.link ?? '',
      tags: [...item.description.tags],
    },
    validateInputOnBlur: true,
    validate: {
      link: (v) =>
        v.trim() && !isWebAddress(v.trim()) ? 'Enter an address that starts with https:// or http://.' : null,
    },
  });
  const changed = save.isError && problemSlug(save.error) === 'stale-preview';
  const submit = form.onSubmit((v) => {
    save.mutate(
      { text: v.text.trim() || null, link: v.link.trim() || null, tags: v.tags, seenAt: item.description.at ?? null },
      {
        onSuccess: () => {
          notify.succeeded({ action: SAVE, subject: item.name });
          onClose();
        },
        onError: (error) => form.setErrors(serverFieldErrors(error, ['text', 'link', 'tags'])),
      },
    );
  }, focusFirstInvalid(form.getInputNode));

  return (
    <Modal opened onClose={onClose} title={`Describe ${item.name}${where ? ` on ${where}` : ''}`}>
      <form noValidate onSubmit={submit}>
        <Stack gap="md">
          <Textarea
            label="What it is for"
            autosize
            minRows={3}
            maxRows={10}
            maxLength={2000}
            data-autofocus
            {...form.getInputProps('text')}
          />
          <TextInput label="Link" placeholder="https://" {...form.getInputProps('link')} />
          <TagsInput
            label="Tags"
            data={[...tags]}
            maxTags={20}
            maxLength={50}
            acceptValueOnBlur
            {...form.getInputProps('tags')}
          />
          <div aria-live="polite">
            {changed ? (
              <Notice tone="warning" title="Someone else changed this">
                Close and open it again to see what they wrote. Yours is not saved.
              </Notice>
            ) : save.isError ? (
              <ErrorState error={save.error} variant="inline" />
            ) : null}
          </div>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" size="xs" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" size="xs" loading={save.isPending}>
              Save
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
