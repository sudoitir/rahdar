import { useState, type ReactNode } from 'react';
import { Button, Popover, SegmentedControl, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';

import { useSaveSearch, type SavedSearch } from './api.ts';
import classes from './SavePopover.module.css';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

const NAME_LIMIT = 120;

interface Values {
  name: string;
  visibility: SavedSearch['visibility'];
}

function taken(name: string): string {
  return `You already have a query called "${name}".`;
}

/**
 * The popover of the Save button (design 2.7): a name and who can see the query. A query loaded from the caller's own
 * saved list offers "Save changes" and "Save as new". Saving never runs the query.
 */
export function SavePopover({
  query,
  loaded,
  opened,
  onOpenChange,
  onSaved,
  children,
}: Readonly<{
  /** The text in the editor now. */
  query: string;
  /** The caller's own saved query the editor was loaded from, if any. */
  loaded: SavedSearch | null;
  opened: boolean;
  onOpenChange: (opened: boolean) => void;
  onSaved: (saved: SavedSearch) => void;
  /** The Save button, which anchors the popover. */
  children: ReactNode;
}>) {
  const save = useSaveSearch();
  const [asNew, setAsNew] = useState(false);
  const form = useForm<Values>({
    mode: 'controlled',
    initialValues: { name: loaded?.name ?? '', visibility: loaded?.visibility ?? 'PRIVATE' },
    validateInputOnBlur: true,
    validate: {
      name: (v) => {
        if (!v.trim()) return 'Enter a name for this query.';
        return v.trim().length > NAME_LIMIT ? `Use ${NAME_LIMIT} characters or fewer.` : null;
      },
    },
  });

  const submit = (changes: boolean) =>
    form.onSubmit((values) => {
      const name = values.name.trim();
      save.mutate(
        { id: changes ? loaded?.id : undefined, name, query, visibility: values.visibility },
        {
          onSuccess: (saved) => {
            notify.succeeded({ action: SAVE, subject: `the query "${saved.name}"` });
            onSaved(saved);
            onOpenChange(false);
            setAsNew(false);
          },
          onError: (error) => {
            if (error.status === 409) form.setFieldError('name', taken(name));
            else
              notify.failed({
                action: SAVE,
                subject: `the query "${name}"`,
                cause: error.message,
                next: 'Try again.',
              });
          },
        },
      );
    }, focusFirstInvalid(form.getInputNode));

  const editing = loaded !== null && !asNew;
  return (
    <Popover opened={opened} onChange={onOpenChange} position="bottom-end" trapFocus returnFocus>
      <Popover.Target>{children}</Popover.Target>
      <Popover.Dropdown aria-label="Save this query">
        <form noValidate onSubmit={submit(editing)} className={classes.form}>
          <TextInput
            label="Name"
            required
            maxLength={NAME_LIMIT}
            data-autofocus
            {...form.getInputProps('name')}
          />
          <div>
            <Text size="sm" fw={500} id="save-visibility" mb={4}>
              Who can see it
            </Text>
            <SegmentedControl
              fullWidth
              size="xs"
              aria-labelledby="save-visibility"
              data={[
                { value: 'PRIVATE', label: 'Only me' },
                { value: 'SHARED', label: 'Everyone' },
              ]}
              {...form.getInputProps('visibility')}
            />
            {form.values.visibility === 'SHARED' ? (
              <p className={classes.note}>
                Everyone who can open Message search sees the query text. Clusters they cannot see are hidden from them.
              </p>
            ) : null}
          </div>
          <div className={classes.actions}>
            <Button variant="default" size="compact-sm" onClick={() => onOpenChange(false)}>
              Cancel
            </Button>
            {loaded ? (
              <Button
                variant="default"
                size="compact-sm"
                loading={save.isPending && !editing}
                onClick={() => {
                  setAsNew(true);
                  void submit(false)();
                }}
              >
                Save as new
              </Button>
            ) : null}
            <Button type="submit" size="compact-sm" loading={save.isPending && editing}>
              {loaded ? 'Save changes' : 'Save'}
            </Button>
          </div>
        </form>
      </Popover.Dropdown>
    </Popover>
  );
}
