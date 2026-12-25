import { useMemo, useState } from 'react';
import { Button, FileButton, Group } from '@mantine/core';
import { IconPlus } from '@tabler/icons-react';
import { Link, useNavigate } from '@tanstack/react-router';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { ICON } from '../../ui/icons.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { useClusters } from '../clusters/index.ts';
import { useBoards, useSaveBoard, type Board } from './api.ts';
import { BoardDialog } from './BoardDialog.tsx';
import { boardIn } from './boardFile.ts';
import classes from './Boards.module.css';
import { freeName, readyBoards, type ReadyBoard } from './ready.ts';

const OPEN: ActionVerb = { verb: 'Open', past: 'Opened', progressive: 'Opening' };

/** The board as a miniature: its panels in their places, each with the shape of what it shows. */
function Miniature({ panels }: Readonly<Pick<ReadyBoard, 'panels'>>) {
  return (
    <span className={classes.miniature} aria-hidden>
      {panels.slice(0, 12).map((panel) => (
        <span key={panel.id} data-kind={panel.kind} data-width={panel.width} />
      ))}
    </span>
  );
}

/** Whose it is, or who else sees it. */
function audienceOf(board: Board): string {
  if (!board.mine) return board.team ? `${board.owner}, ${board.team.name}` : `By ${board.owner}`;
  if (board.audience === 'EVERYONE') return 'Everyone';
  return board.team ? `Team ${board.team.name}` : 'Only you';
}

function Boards({
  title,
  boards,
  says,
}: Readonly<{ title: string; boards: readonly ReadyBoard[]; says?: (board: ReadyBoard) => string }>) {
  if (boards.length === 0) return null;
  const id = `boards-${title.toLowerCase().replaceAll(' ', '-')}`;
  return (
    <section aria-labelledby={id} data-as-section="">
      <h2 id={id} className={classes.heading}>
        {title}
      </h2>
      <ul className={classes.boards}>
        {boards.map((board) => (
          <li key={board.id}>
            <Miniature panels={board.panels} />
            <Link to={`/boards/${board.id}` as never} className={classes.name}>
              {board.name}
            </Link>
            {says ? <span className={classes.says}>{says(board)}</span> : null}
          </li>
        ))}
      </ul>
    </section>
  );
}

/** Every board there is: the viewer's own, those shared with them, and those that come with the clusters. */
export function BoardsPage() {
  const query = useBoards();
  const clusters = useClusters();
  const save = useSaveBoard();
  const navigate = useNavigate();
  const [naming, setNaming] = useState(false);
  const ready = useMemo(() => (clusters.data ? readyBoards(clusters.data) : []), [clusters.data]);
  const boards = query.data ?? [];
  const mine = boards.filter((b) => b.mine);
  const open = (board: Board, edit?: true) =>
    void navigate({ to: '/boards/$boardId', params: { boardId: board.id }, search: { edit } } as never);
  const says = (board: ReadyBoard) => audienceOf(board as Board);

  const take = async (file: File | null) => {
    if (!file) return;
    const subject = `"${file.name}"`;
    const next = 'Choose a file that was downloaded from a board.';
    const draft = boardIn(await file.text());
    if (!draft) {
      notify.failed({ action: OPEN, subject, cause: 'It does not hold a board.', next });
      return;
    }
    const name = freeName(
      draft.name,
      mine.map((b) => b.name),
    );
    save.mutate(
      { draft: { ...draft, name } },
      {
        onSuccess: (board) => open(board),
        onError: (e) => notify.failed({ action: OPEN, subject, cause: e.message, next }),
      },
    );
  };

  return (
    <Page>
      <PageHeader
        title="Boards"
        actions={
          <Group gap="xs" wrap="nowrap">
            <FileButton accept="application/json,.json" onChange={(file) => void take(file)}>
              {(props) => (
                <Button {...props} variant="default" size="xs" loading={save.isPending}>
                  Open a file
                </Button>
              )}
            </FileButton>
            <Button size="xs" leftSection={<IconPlus size={ICON.sm} aria-hidden />} onClick={() => setNaming(true)}>
              New board
            </Button>
          </Group>
        }
      />
      {query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : null}
      {query.isPending ? <LoadingState label="Loading the boards" blockSize="12rem" /> : null}
      <Boards title="Yours" boards={mine} says={says} />
      <Boards title="Shared with you" boards={boards.filter((b) => !b.mine)} says={says} />
      <Boards title="Ready-made" boards={ready} />
      {query.data?.length === 0 && ready.length === 0 && !clusters.isPending ? (
        <EmptyState kind="empty" title="No boards yet" description="Put the metrics you watch on one page." />
      ) : null}
      {naming ? <BoardDialog onClose={() => setNaming(false)} onSaved={(board) => open(board, true)} /> : null}
    </Page>
  );
}
