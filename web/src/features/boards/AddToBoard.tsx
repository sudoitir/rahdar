import { useState } from 'react';
import { ActionIcon, Menu } from '@mantine/core';
import { IconLayoutGridAdd } from '@tabler/icons-react';
import { useNavigate } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import type { ChartShown, SlotProps } from '../../kernel/slots.ts';
import { ICON } from '../../ui/icons.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useClusters, type ClusterSummary } from '../clusters/index.ts';
import { draftOf, useBoards, useSaveBoard, type Board, type Panel } from './api.ts';
import { exactly, metricOf } from './metrics.ts';
import { freeName, panelOf } from './ready.ts';

const ADD: ActionVerb = { verb: 'Add', past: 'Added', progressive: 'Adding' };

/** The chart as a panel that keeps saying what it is about, away from the page it was on. */
function panelFor({ metric, clusterId, subscription }: ChartShown, clusters: readonly ClusterSummary[]): Panel {
  const about = subscription ?? clusters.find((c) => c.id === clusterId)?.name;
  return panelOf({
    kind: 'CHART',
    metric,
    // The server takes a title of 120 characters.
    title: about ? `${metricOf(metric).label} · ${about}`.slice(0, 120) : null,
    clusters: clusterId ? [clusterId] : [],
    name: subscription ? exactly(subscription) : null,
  });
}

/** In a chart's heading: puts it on one of the viewer's boards, or on a new one. */
export function AddToBoard({ title, charts }: SlotProps['chart.actions']) {
  const [opened, setOpened] = useState(false);
  // Here and not in the menu, which is gone by the time the answer comes.
  const save = useSaveBoard();
  const navigate = useNavigate();
  const failed = (subject: string) => (error: ApiError) =>
    notify.failed({ action: ADD, subject, cause: error.message, next: 'Try again.' });

  const choose = (board: Board | undefined, name: string, clusters: readonly ClusterSummary[]) => {
    const panels = charts.map((chart) => panelFor(chart, clusters));
    const subject = `${title} to board "${name}"`;
    if (board) {
      save.mutate(
        { id: board.id, draft: { ...draftOf(board), panels: [...board.panels, ...panels] } },
        { onSuccess: () => notify.succeeded({ action: ADD, subject }), onError: failed(subject) },
      );
      return;
    }
    save.mutate(
      { draft: { name, range: '6h', panels, audience: 'PRIVATE' } },
      {
        onSuccess: (made) =>
          void navigate({ to: '/boards/$boardId', params: { boardId: made.id }, search: { edit: true } } as never),
        onError: failed(subject),
      },
    );
  };

  return (
    <Menu position="bottom-end" opened={opened} onChange={setOpened}>
      <Menu.Target>
        <ActionIcon
          variant="subtle"
          size="input-xs"
          loading={save.isPending}
          aria-label={`Add ${title} to a board`}
          title="Add to a board"
        >
          <IconLayoutGridAdd size={ICON.md} aria-hidden />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>{opened ? <Choices title={title} onChoose={choose} /> : null}</Menu.Dropdown>
    </Menu>
  );
}

/** Read when the menu opens, so a page of charts asks for no boards. */
function Choices({
  title,
  onChoose,
}: Readonly<{
  title: string;
  /** Without a board: a new one of this name. */
  onChoose: (board: Board | undefined, name: string, clusters: readonly ClusterSummary[]) => void;
}>) {
  const boards = useBoards();
  const clusters = useClusters();
  // Without the clusters a panel could not say which one it is about.
  if (boards.isError || clusters.isError) return <Menu.Label>Your boards could not be read.</Menu.Label>;
  if (!boards.data || !clusters.data) return <Menu.Label>Reading your boards…</Menu.Label>;
  const mine = boards.data.filter((board) => board.mine);
  const name = freeName(
    title,
    mine.map((board) => board.name),
  );
  return (
    <>
      <Menu.Label>Add to a board</Menu.Label>
      {mine.map((board) => (
        <Menu.Item key={board.id} onClick={() => onChoose(board, board.name, clusters.data)}>
          {board.name}
        </Menu.Item>
      ))}
      <Menu.Item onClick={() => onChoose(undefined, name, clusters.data)}>New board</Menu.Item>
    </>
  );
}
