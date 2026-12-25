import { useMemo, useRef, useState, type DragEvent, type KeyboardEvent, type ReactNode } from 'react';
import { ActionIcon, Button, Group, Menu, Select } from '@mantine/core';
import { IconDots, IconGripVertical, IconPencil, IconPlus } from '@tabler/icons-react';
import { Link, useBlocker, useNavigate, useParams, useSearch } from '@tanstack/react-router';
import { useQueryClient } from '@tanstack/react-query';

import { ChartCursorContext, chartCursor } from '../../kernel/metrics/chartCursor.ts';
import { METRIC_RANGES } from '../../kernel/time/ranges.ts';
import { TimeControl } from '../../kernel/time/TimeControl.tsx';
import { useTimeWindow } from '../../kernel/time/useTimeWindow.ts';
import a11y from '../../ui/a11y.module.css';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { download } from '../../ui/download.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { ICON } from '../../ui/icons.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Split } from '../../ui/Split.tsx';
import { useClusters } from '../clusters/index.ts';
import {
  draftOf,
  isChanged,
  isKnown,
  panelRead,
  useBoard,
  useBoards,
  useSaveBoard,
  type Board,
  type Panel,
  type SeriesAnswer,
} from './api.ts';
import classes from './Board.module.css';
import { BoardDialog } from './BoardDialog.tsx';
import { fileName, fileOf } from './boardFile.ts';
import { BoardPanel } from './BoardPanel.tsx';
import { titleOf } from './metrics.ts';
import { PanelEditor } from './PanelEditor.tsx';
import { copyOf, freeName, newId, panelOf, readyBoards, type ReadyBoard } from './ready.ts';
import type { BoardSearch } from './search.ts';
import { csvOf } from './series.ts';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };
const COPY: ActionVerb = { verb: 'Copy', past: 'Copied', progressive: 'Copying' };

/** The panels as they are being changed, and when the board they were taken from was last changed. */
interface Draft {
  panels: Panel[];
  seen: string | undefined;
}

const STORED = /^[0-9a-f]{8}-[0-9a-f-]{27}$/i;

/** Moves the panel `id` to where `to` counts, among the others. */
function moved(panels: readonly Panel[], id: string, to: number): Panel[] {
  const panel = panels.find((p) => p.id === id);
  if (!panel) return [...panels];
  const rest = panels.filter((p) => p !== panel);
  return [...rest.slice(0, to), panel, ...rest.slice(to)];
}

/** One board: read by everyone it is shared with, and changed in place by whoever owns it. */
export function BoardPage() {
  const { boardId } = useParams({ strict: false }) as { boardId: string };
  const stored = STORED.test(boardId);
  const query = useBoard(boardId, stored);
  const clusters = useClusters();
  const ready = useMemo(() => (clusters.data ? readyBoards(clusters.data) : []), [clusters.data]);
  // Deleted, or no longer shared: what was read before is not shown as if it were there.
  const gone = query.error?.status === 404;
  const board = stored ? (gone ? undefined : query.data) : ready.find((b) => b.id === boardId);

  if (board) return <Shown key={boardId} board={board} stored={stored ? (board as Board) : undefined} />;
  const failed = stored ? query : clusters;
  return (
    <Page>
      <PageHeader title="Board" parent={<AllBoards />} />
      {failed.isError && failed.error.status !== 404 ? (
        <ErrorState error={failed.error} onRetry={() => void failed.refetch()} />
      ) : failed.isPending ? (
        <LoadingState label="Loading the board" blockSize="24rem" />
      ) : (
        <EmptyState
          kind="empty"
          title="There is no such board"
          description="It was deleted, or it is not shared with you."
          action={
            <Button component={Link} to="/boards" variant="default" size="xs">
              All boards
            </Button>
          }
        />
      )}
    </Page>
  );
}

const AllBoards = () => (
  <Link to={'/boards' as never} className={classes.parent}>
    Boards
  </Link>
);

function Shown({ board, stored }: Readonly<{ board: ReadyBoard; stored: Board | undefined }>) {
  const { cluster, edit } = useSearch({ strict: false }) as BoardSearch;
  const navigate = useNavigate();
  const qc = useQueryClient();
  const clusters = useClusters().data ?? [];
  const boards = useBoards();
  const save = useSaveBoard();
  const time = useTimeWindow(METRIC_RANGES.find((r) => r === board.range) ?? '6h');
  const [cursor] = useState(chartCursor);
  const [draft, setDraft] = useState<Draft | null>(null);
  const latest = useRef<Draft | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [sharing, setSharing] = useState(false);
  const leaving = useRef(false);
  const editing = Boolean(edit && stored?.mine);
  const panels = (editing && draft?.panels) || board.panels;
  const changed = editing && draft !== null && JSON.stringify(draft.panels) !== JSON.stringify(board.panels);
  const chosen = editing ? panels.find((p) => p.id === open) : undefined;

  const search = (change: Partial<BoardSearch>) =>
    void navigate({ to: '.', search: (prev: BoardSearch) => ({ ...prev, ...change }) } as never);
  const blocker = useBlocker({
    // Another time or cluster on the same board leaves nothing behind.
    shouldBlockFn: ({ current, next }) =>
      changed &&
      !leaving.current &&
      !(next.pathname === current.pathname && (next.search as BoardSearch).edit === true),
    enableBeforeUnload: () => changed && !leaving.current,
    withResolver: true,
  });
  const keep = (next: Draft | null) => {
    latest.current = next;
    setDraft(next);
  };
  const stop = () => {
    leaving.current = true;
    keep(null);
    setOpen(null);
    search({ edit: undefined });
    // The navigation has asked by then.
    setTimeout(() => {
      leaving.current = false;
    });
  };

  const change = (next: Panel[]) =>
    keep({ panels: next, seen: latest.current ? latest.current.seen : stored?.updatedAt });
  const add = () => {
    const panel = panelOf({ kind: 'CHART' });
    change([...panels, panel]);
    setOpen(panel.id);
  };
  const store = () => {
    if (!stored) return;
    if (!changed || !draft) {
      stop();
      return;
    }
    const subject = `board "${stored.name}"`;
    save.mutate(
      { id: stored.id, draft: { ...draftOf(stored), panels: draft.panels, updatedAt: draft.seen } },
      {
        onSuccess: (saved) => {
          notify.succeeded({ action: SAVE, subject });
          // A change made while this one was on its way is still to be saved.
          if (latest.current && latest.current !== draft) keep({ ...latest.current, seen: saved.updatedAt });
          else stop();
        },
        onError: (error) => {
          const stale = isChanged(error);
          // Saving once more is then a decision, made knowing that something else is there.
          if (stale && latest.current) keep({ ...latest.current, seen: undefined });
          notify.failed({
            action: SAVE,
            subject,
            cause: error.message,
            next: stale ? 'Save again to put your panels in place of the ones there.' : 'Your changes are still here.',
          });
        },
      },
    );
  };
  const copy = () => {
    const mine = (boards.data ?? []).filter((b) => b.mine).map((b) => b.name);
    const name = freeName(stored?.mine ? `${board.name} copy` : board.name, mine);
    save.mutate(
      { draft: copyOf(board, name) },
      {
        onSuccess: (made) =>
          void navigate({ to: '/boards/$boardId', params: { boardId: made.id }, search: { edit: true } } as never),
        onError: (error) =>
          notify.failed({ action: COPY, subject: `board "${board.name}"`, cause: error.message, next: 'Try again.' }),
      },
    );
  };
  const csv = (panel: Panel) => {
    const asked = qc.getQueryData<SeriesAnswer>(panelRead(panel, time, cluster).queryKey);
    if (asked) download(fileName(titleOf(panel), 'csv'), csvOf(asked, titleOf(panel)), 'text/csv');
  };

  return (
    <ChartCursorContext value={cursor}>
      <Page>
        <PageHeader
          title={board.name}
          parent={<AllBoards />}
          meta={stored && !stored.mine ? <span>By {stored.owner}</span> : undefined}
          actions={
            <Group gap="xs" wrap="nowrap">
              {clusters.length > 1 && !editing ? (
                <Select
                  aria-label="Cluster"
                  size="xs"
                  placeholder="Filter by cluster"
                  clearable
                  searchable
                  data={clusters.map((c) => ({ value: c.id, label: c.name }))}
                  value={cluster ?? null}
                  onChange={(next) => search({ cluster: next ?? undefined })}
                />
              ) : null}
              <TimeControl shown={time} />
              {editing ? (
                <>
                  <Button
                    variant="default"
                    size="xs"
                    leftSection={<IconPlus size={ICON.sm} aria-hidden />}
                    onClick={add}
                  >
                    Add panel
                  </Button>
                  <Button variant="default" size="xs" onClick={() => search({ edit: undefined })}>
                    Cancel
                  </Button>
                  <Button size="xs" loading={save.isPending} onClick={store}>
                    Save
                  </Button>
                </>
              ) : (
                <>
                  {stored?.mine ? (
                    <Button variant="default" size="xs" onClick={() => search({ edit: true, cluster: undefined })}>
                      Edit
                    </Button>
                  ) : (
                    <Button variant="default" size="xs" loading={save.isPending} onClick={copy}>
                      Copy to edit
                    </Button>
                  )}
                  <Menu position="bottom-end">
                    <Menu.Target>
                      <ActionIcon variant="default" size="input-xs" aria-label="More for this board">
                        <IconDots size={ICON.md} aria-hidden />
                      </ActionIcon>
                    </Menu.Target>
                    <Menu.Dropdown>
                      {stored?.mine ? (
                        <>
                          <Menu.Item onClick={() => setSharing(true)}>Rename, share or delete…</Menu.Item>
                          <Menu.Item onClick={copy}>Make a copy</Menu.Item>
                        </>
                      ) : null}
                      <Menu.Item
                        onClick={() => download(fileName(board.name, 'json'), fileOf(board), 'application/json')}
                      >
                        Download as a file
                      </Menu.Item>
                    </Menu.Dropdown>
                  </Menu>
                </>
              )}
            </Group>
          }
        />
        <Split
          detailLabel="The panel's settings"
          onClose={() => setOpen(null)}
          detail={
            chosen ? (
              <PanelEditor
                key={chosen.id}
                panel={chosen}
                onChange={(next) => change(panels.map((p) => (p.id === next.id ? next : p)))}
                onClose={() => setOpen(null)}
              />
            ) : null
          }
          list={
            panels.length === 0 ? (
              <EmptyState
                kind="empty"
                title="Nothing on this board yet"
                description="A panel is a chart, a figure, a top list or the alerts that fire."
                action={
                  stored?.mine ? (
                    <Button
                      size="xs"
                      onClick={() => {
                        if (!editing) search({ edit: true });
                        add();
                      }}
                    >
                      Add panel
                    </Button>
                  ) : undefined
                }
              />
            ) : (
              <Panels
                panels={panels}
                editing={editing}
                open={chosen?.id}
                onOpen={setOpen}
                onChange={change}
                onCsv={csv}
                draw={(panel, parts) => (
                  <BoardPanel panel={panel} time={time} cluster={editing ? undefined : cluster} {...parts} />
                )}
              />
            )
          }
        />
      </Page>
      {sharing && stored ? (
        <BoardDialog
          board={stored}
          onClose={() => setSharing(false)}
          onSaved={() => setSharing(false)}
          onStale={() => {
            setSharing(false);
            notify.failed({
              action: SAVE,
              subject: `board "${stored.name}"`,
              cause: 'It was changed somewhere else after you opened it.',
              next: 'Open the dialog again to see it as it is now.',
            });
          }}
          onDeleted={() => void navigate({ to: '/boards' } as never)}
        />
      ) : null}
      <ConfirmDialog
        opened={blocker.status === 'blocked'}
        onClose={() => blocker.reset?.()}
        title="Discard your changes?"
        consequence="What you changed on this board is not saved."
        confirmLabel="Discard changes"
        dismissLabel="Keep editing"
        onConfirm={() => {
          keep(null);
          setOpen(null);
          blocker.proceed?.();
        }}
      />
    </ChartCursorContext>
  );
}

/** The panels in their order. While the board is changed each has a handle: dragged, or moved with the arrow keys. */
function Panels({
  panels,
  editing,
  open,
  onOpen,
  onChange,
  onCsv,
  draw,
}: Readonly<{
  panels: readonly Panel[];
  editing: boolean;
  open: string | undefined;
  onOpen: (id: string) => void;
  onChange: (next: Panel[]) => void;
  onCsv: (panel: Panel) => void;
  draw: (panel: Panel, parts: { actions?: ReactNode; handle?: ReactNode }) => ReactNode;
}>) {
  const [dragged, setDragged] = useState<string | null>(null);
  const [over, setOver] = useState<{ id: string; after: boolean } | null>(null);
  const [said, setSaid] = useState('');

  const drop = () => {
    if (dragged && over && over.id !== dragged) {
      const to = panels.filter((p) => p.id !== dragged).findIndex((p) => p.id === over.id);
      onChange(moved(panels, dragged, to + (over.after ? 1 : 0)));
    }
    setDragged(null);
    setOver(null);
  };
  const press = (event: KeyboardEvent, panel: Panel, i: number) => {
    const by = { ArrowLeft: -1, ArrowUp: -1, ArrowRight: 1, ArrowDown: 1 }[event.key];
    if (!by || i + by < 0 || i + by >= panels.length) return;
    event.preventDefault();
    onChange(moved(panels, panel.id, i + by));
    setSaid(`${titleOf(panel)}, ${i + by + 1} of ${panels.length}`);
    const handle = event.currentTarget as HTMLElement;
    requestAnimationFrame(() => handle.focus());
  };
  return (
    <div className={classes.board}>
      <ol className={classes.grid}>
        {panels.map((panel, i) => {
          const title = titleOf(panel);
          const drag = editing
            ? {
                onDragOver: (event: DragEvent<HTMLElement>) => {
                  if (!dragged) return;
                  event.preventDefault();
                  const box = event.currentTarget.getBoundingClientRect();
                  const after = event.clientX > box.left + box.width / 2;
                  if (over?.id !== panel.id || over.after !== after) setOver({ id: panel.id, after });
                },
                onDrop: (event: DragEvent) => {
                  event.preventDefault();
                  drop();
                },
              }
            : {};
          return (
            <li
              key={panel.id}
              className={classes.panel}
              data-width={panel.width}
              data-chosen={open === panel.id || undefined}
              data-dragged={dragged === panel.id || undefined}
              data-drop={over?.id === panel.id && dragged !== panel.id ? (over.after ? 'after' : 'before') : undefined}
              {...drag}
            >
              {draw(panel, {
                handle: editing ? (
                  <ActionIcon
                    variant="transparent"
                    className={classes.handle}
                    aria-label={`Move ${title}`}
                    draggable
                    onDragStart={(event) => {
                      event.dataTransfer.effectAllowed = 'move';
                      event.dataTransfer.setData('text/plain', title);
                      const card = event.currentTarget.closest('li');
                      if (card) event.dataTransfer.setDragImage(card, 16, 16);
                      setDragged(panel.id);
                    }}
                    onDragEnd={() => {
                      setDragged(null);
                      setOver(null);
                    }}
                    onKeyDown={(event) => press(event, panel, i)}
                  >
                    <IconGripVertical size={ICON.sm} aria-hidden />
                  </ActionIcon>
                ) : undefined,
                actions: editing ? (
                  <>
                    <ActionIcon
                      variant="subtle"
                      size="sm"
                      className={classes.menu}
                      aria-label={`Edit ${title}`}
                      onClick={() => onOpen(panel.id)}
                    >
                      <IconPencil size={ICON.sm} aria-hidden />
                    </ActionIcon>
                    <PanelMenu title={title}>
                      <Menu.Item
                        onClick={() => {
                          const copy = { ...panel, id: newId() };
                          onChange([...panels.slice(0, i + 1), copy, ...panels.slice(i + 1)]);
                          onOpen(copy.id);
                        }}
                      >
                        Duplicate
                      </Menu.Item>
                      <Menu.Item onClick={() => onChange(panels.filter((p) => p !== panel))}>Remove</Menu.Item>
                    </PanelMenu>
                  </>
                ) : panel.kind === 'ALERTS' || !isKnown(panel) ? undefined : (
                  <PanelMenu title={title}>
                    <Menu.Item onClick={() => onCsv(panel)}>Download as CSV</Menu.Item>
                  </PanelMenu>
                ),
              })}
            </li>
          );
        })}
      </ol>
      <div aria-live="polite" className={a11y.visuallyHidden}>
        {said}
      </div>
    </div>
  );
}

function PanelMenu({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  return (
    <Menu position="bottom-end">
      <Menu.Target>
        <ActionIcon variant="subtle" size="sm" className={classes.menu} aria-label={`More for ${title}`}>
          <IconDots size={ICON.sm} aria-hidden />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>{children}</Menu.Dropdown>
    </Menu>
  );
}
