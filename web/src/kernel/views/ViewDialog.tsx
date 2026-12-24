import { useState } from 'react';
import { Button, Checkbox, Group, Modal, Radio, Stack, TextInput } from '@mantine/core';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { DialogActions } from '../../ui/DialogActions.tsx';
import { useCan } from '../auth/useCan.ts';
import { readWindow, windowLabel, withoutWindow } from '../time/window.ts';
import { draftOf, useDeleteView, useSaveView, type SavedView, type SavedViewRequest } from './api.ts';

const TEAM = 'team:';

/** Names a view and says who may open it; for one that exists, also renames, shares or deletes it. */
export function ViewDialog({
  view,
  shown,
  timed,
  onClose,
  onSaved,
  onDeleted,
}: Readonly<{
  /** The view to change; without it a new one is made of `shown`. */
  view: SavedView | undefined;
  shown: Pick<SavedViewRequest, 'page' | 'tables'> & { search: Record<string, unknown> };
  /** The view the new one starts from holds a time. */
  timed: boolean;
  onClose: () => void;
  onSaved: (view: SavedView) => void;
  onDeleted: () => void;
}>) {
  const save = useSaveView();
  const remove = useDeleteView();
  const { teams } = useCan();
  const [name, setName] = useState(view?.name ?? '');
  const [who, setWho] = useState<string>(view?.team ? TEAM + view.team.id : (view?.audience ?? 'PRIVATE'));
  const window = view ? undefined : readWindow(shown.search);
  const [keepTime, setKeepTime] = useState(timed);
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // A team the owner has left still has the view until they say otherwise.
  const choices = teams.map(({ teamId, teamName }) => ({ id: teamId, name: teamName }));
  if (view?.team && !choices.some((team) => team.id === view.team?.id)) choices.push(view.team);

  const submit = () => {
    if (!name.trim()) {
      setError('Name the view.');
      return;
    }
    const teamId = who.startsWith(TEAM) ? who.slice(TEAM.length) : undefined;
    const draft: SavedViewRequest = {
      ...(view ? draftOf(view) : { ...shown, search: keepTime ? shown.search : withoutWindow(shown.search) }),
      name: name.trim(),
      audience: teamId ? 'TEAM' : (who as 'PRIVATE' | 'EVERYONE'),
      teamId,
    };
    save.mutate({ id: view?.id, draft }, { onSuccess: onSaved, onError: (failure) => setError(failure.message) });
  };
  const drop = (gone: SavedView) =>
    remove.mutate(gone.id, {
      onSuccess: onDeleted,
      onError: (failure) => {
        setDeleting(false);
        setError(failure.message);
      },
    });

  if (view && deleting) {
    return (
      <ConfirmDialog
        opened
        onClose={() => setDeleting(false)}
        title={`Delete ${view.name}`}
        tone="danger"
        pending={remove.isPending}
        confirmLabel="Delete view"
        consequence={
          view.audience === 'PRIVATE'
            ? 'Links to it stop working. This cannot be undone.'
            : `${view.team ? `Team ${view.team.name}` : 'Everyone'} loses it too, and links to it stop working. This cannot be undone.`
        }
        onConfirm={() => drop(view)}
      />
    );
  }
  return (
    <Modal opened onClose={onClose} title={view ? 'Change view' : 'Save view'}>
      <form
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <Stack gap="md">
          <TextInput
            label="Name"
            data-autofocus
            maxLength={80}
            value={name}
            error={error}
            onChange={(event) => {
              setName(event.currentTarget.value);
              setError(null);
            }}
          />
          {window ? (
            <Checkbox
              label={`Always show ${windowLabel(window).replace(/^Last/, 'the last')}`}
              checked={keepTime}
              onChange={(event) => setKeepTime(event.currentTarget.checked)}
            />
          ) : null}
          <Radio.Group
            label="Who can open it"
            description="Each person still sees only what they have access to."
            value={who}
            onChange={setWho}
          >
            <Stack gap="xs" mt="sm">
              <Radio value="PRIVATE" label="Only me" />
              {choices.map((team) => (
                <Radio key={team.id} value={TEAM + team.id} label={`Team ${team.name}`} />
              ))}
              <Radio value="EVERYONE" label="Everyone who signs in" />
            </Stack>
          </Radio.Group>
          <Group justify="space-between" wrap="nowrap">
            {view ? (
              <Button variant="subtle" onClick={() => setDeleting(true)}>
                Delete view
              </Button>
            ) : (
              <span />
            )}
            <DialogActions>
              <Button variant="default" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" loading={save.isPending}>
                Save
              </Button>
            </DialogActions>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
