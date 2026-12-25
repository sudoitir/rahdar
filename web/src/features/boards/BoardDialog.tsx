import { useState } from 'react';
import { Button, Group, Modal, Radio, Select, Stack, TextInput } from '@mantine/core';

import { useCan } from '../../kernel/auth/useCan.ts';
import { METRIC_RANGES } from '../../kernel/time/ranges.ts';
import { RANGE_WORDS } from '../../kernel/time/window.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { DialogActions } from '../../ui/DialogActions.tsx';
import { draftOf, isChanged, useDeleteBoard, useSaveBoard, type Board, type BoardRequest } from './api.ts';

const TEAM = 'team:';

/** Names a board, says what time it opens with and who may open it; one that exists can also be deleted. */
export function BoardDialog({
  board,
  start,
  onClose,
  onSaved,
  onDeleted,
  onStale,
}: Readonly<{
  /** The board to change; without it a new one is made of `start`. */
  board?: Board;
  start?: BoardRequest;
  onClose: () => void;
  onSaved: (board: Board) => void;
  onDeleted?: () => void;
  /** It was changed somewhere else after it was read, so what is written here is not saved. */
  onStale?: () => void;
}>) {
  const save = useSaveBoard();
  const remove = useDeleteBoard();
  const { teams } = useCan();
  const from: BoardRequest = board ? draftOf(board) : (start ?? { name: '', range: '6h', panels: [] });
  const [name, setName] = useState(from.name);
  const [range, setRange] = useState(from.range);
  const [who, setWho] = useState<string>(board?.team ? TEAM + board.team.id : (from.audience ?? 'PRIVATE'));
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // A team the owner has left still has the board until they say otherwise.
  const choices = teams.map(({ teamId, teamName }) => ({ id: teamId, name: teamName }));
  if (board?.team && !choices.some((team) => team.id === board.team?.id)) choices.push(board.team);

  if (board && deleting) {
    return (
      <ConfirmDialog
        opened
        onClose={() => setDeleting(false)}
        title={`Delete ${board.name}`}
        tone="danger"
        pending={remove.isPending}
        confirmLabel="Delete board"
        consequence={
          board.audience === 'PRIVATE'
            ? 'Links to it stop working. This cannot be undone.'
            : `${board.team ? `Team ${board.team.name}` : 'Everyone'} loses it too, and links to it stop working. This cannot be undone.`
        }
        onConfirm={() =>
          remove.mutate(board.id, {
            onSuccess: onDeleted,
            onError: (failure) => {
              setDeleting(false);
              setError(failure.message);
            },
          })
        }
      />
    );
  }
  const submit = () => {
    if (!name.trim()) {
      setError('Name the board.');
      return;
    }
    const teamId = who.startsWith(TEAM) ? who.slice(TEAM.length) : undefined;
    const audience = teamId ? 'TEAM' : (who as 'PRIVATE' | 'EVERYONE');
    save.mutate(
      { id: board?.id, draft: { ...from, name: name.trim(), range, audience, teamId } },
      {
        onSuccess: onSaved,
        onError: (failure) => (isChanged(failure) && onStale ? onStale() : setError(failure.message)),
      },
    );
  };
  return (
    <Modal opened onClose={onClose} title={board ? 'Name and sharing' : 'New board'}>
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
          <Select
            label="Opens with"
            allowDeselect={false}
            data={METRIC_RANGES.map((value) => ({ value, label: RANGE_WORDS[value] }))}
            value={range}
            onChange={(next) => setRange(next ?? range)}
          />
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
            {board ? (
              <Button variant="subtle" onClick={() => setDeleting(true)}>
                Delete board
              </Button>
            ) : (
              <span />
            )}
            <DialogActions>
              <Button variant="default" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" loading={save.isPending}>
                {board ? 'Save' : 'Create'}
              </Button>
            </DialogActions>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
