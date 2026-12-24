import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import { requestAll } from '../../kernel/api/paging.ts';
import { request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { rangeSpec } from '../../kernel/time/ranges.ts';
import type { ShownWindow } from '../../kernel/time/useTimeWindow.ts';

type Schemas = components['schemas'];

export type Board = Schemas['BoardView'];
export type BoardRequest = Schemas['BoardRequest'];
export type Panel = Schemas['Panel'];
export type SeriesAnswer = Schemas['SeriesQueryResponse'];
export type QueriedSeries = Schemas['QueriedSeries'];

const keys = {
  all: ['boards'] as const,
  one: (id: string) => ['boards', 'one', id] as const,
};

/** The board a change was made to is no longer the one there is. */
export const isChanged = (error: ApiError) => error.type.endsWith('/board-changed');

/** Every board the viewer may open, their own first. */
export function useBoards(): UseQueryResult<Board[], ApiError> {
  return useQuery({ queryKey: [...keys.all, 'list'], queryFn: () => requestAll<Board>('/boards') });
}

export function useBoard(id: string, enabled: boolean): UseQueryResult<Board, ApiError> {
  return useQuery({ queryKey: keys.one(id), queryFn: () => request<Board>(`/boards/${id}`), enabled });
}

/** What a board is, as the server takes it back: refused when the board has been changed since it was read. */
export const draftOf = ({ name, range, panels, audience, team, updatedAt }: Board): BoardRequest => ({
  name,
  range,
  panels,
  audience,
  teamId: team?.id,
  updatedAt,
});

/** Creates a board, or changes the one `id` names. */
export function useSaveBoard() {
  const qc = useQueryClient();
  return useMutation<Board, ApiError, { id?: string; draft: BoardRequest }>({
    mutationFn: ({ id, draft }) =>
      request<Board>(id ? `/boards/${id}` : '/boards', { method: id ? 'PUT' : 'POST', body: JSON.stringify(draft) }),
    onSuccess: (saved) => {
      qc.setQueryData(keys.one(saved.id), saved);
      void qc.invalidateQueries({ queryKey: [...keys.all, 'list'] });
    },
    onError: (error, { id }) => {
      if (id && isChanged(error)) void qc.invalidateQueries({ queryKey: keys.one(id) });
    },
  });
}

export function useDeleteBoard() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request<void>(`/boards/${id}`, { method: 'DELETE' }),
    onSuccess: (_, id) => {
      qc.removeQueries({ queryKey: keys.one(id) });
      qc.setQueryData<Board[]>([...keys.all, 'list'], (boards) => boards?.filter((board) => board.id !== id));
      void qc.invalidateQueries({ queryKey: [...keys.all, 'list'] });
    },
  });
}

/** Past this many lines a chart names none of them well. */
export const DEFAULT_TOP = 5;

/**
 * The clusters a panel reads on a page narrowed to `cluster`: none named is every one the viewer sees, and null says
 * that the panel is about others.
 */
export function clustersOf(panel: Panel, cluster: string | undefined): string[] | null {
  const own = panel.clusters ?? [];
  if (!cluster) return own;
  return own.length === 0 || own.includes(cluster) ? [cluster] : null;
}

/** Whether it draws a line or a row for each of something. */
export const isSplit = (panel: Panel) => panel.kind === 'TOP' || (panel.splitBy ?? 'TOTAL') !== 'TOTAL';

/** A panel of a newer release: read, and neither drawn nor changed. */
export const isKnown = (panel: Panel) => panel.kind !== 'UNKNOWN' && (panel.kind !== 'CHART' || Boolean(panel.splitBy));

/** A user's reads wait for each other on the server, for a time that ends: a board asks a few at once and the rest after. */
const AT_ONCE = 4;
let asking = 0;
const waiting: (() => void)[] = [];

async function inTurn<T>(read: () => Promise<T>): Promise<T> {
  if (asking >= AT_ONCE) await new Promise<void>((resolve) => waiting.push(resolve));
  else asking++;
  try {
    return await read();
  } finally {
    // The turn goes to the next one, so nobody else takes it in between.
    const next = waiting.shift();
    if (next) next();
    else asking--;
  }
}

/** What a panel asks, over the page's window: the address it reads, and the key its answer is kept under. */
export function panelRead(panel: Panel, time: ShownWindow, cluster: string | undefined) {
  const clusters = clustersOf(panel, cluster);
  const search = new URLSearchParams({
    metric: panel.metric ?? '',
    splitBy: panel.kind === 'FIGURE' ? 'TOTAL' : (panel.splitBy ?? 'TOTAL'),
    top: String(panel.top ?? DEFAULT_TOP),
    // Beside many lines the time before is not drawn, so it is not asked for.
    compare: String(Boolean(panel.compare) && (panel.kind === 'FIGURE' || (panel.kind === 'CHART' && !isSplit(panel)))),
  });
  for (const id of clusters ?? []) search.append('cluster', id);
  if (panel.name) search.set('name', panel.name);
  const asked = search.toString();
  const spec = time.live && time.window?.range ? rangeSpec(time.window.range) : undefined;
  if (time.from) search.set('from', time.from);
  if (time.to) search.set('to', time.to);
  if (spec) search.set('step', spec.step);
  return {
    path: `/metrics/query?${search}`,
    asked,
    queryKey: [...keys.all, 'series', asked, time.from, time.to, spec?.step] as const,
    enabled: clusters !== null && Boolean(panel.metric && time.from && time.to),
    // A live window moves by whole buckets, and moving it asks again; a fixed one does not change.
    staleTime: spec ? spec.stepMs : Infinity,
  };
}

/** A panel's answer. The last one stays while the next one is read. */
export function usePanelSeries(
  panel: Panel,
  time: ShownWindow,
  cluster: string | undefined,
): UseQueryResult<SeriesAnswer, ApiError> {
  const { path, asked, ...read } = panelRead(panel, time, cluster);
  return useQuery({
    ...read,
    queryFn: () => inTurn(() => request<SeriesAnswer>(path)),
    placeholderData: (before, query) => (query?.queryKey[2] === asked ? before : undefined),
  });
}

/** Every alert that fires, for all the panels at once. */
export const useFiring = (): UseQueryResult<Schemas['AlertFiringView'][], ApiError> =>
  useQuery({
    queryKey: ['alerts', 'firing', 'all'],
    queryFn: () => requestAll<Schemas['AlertFiringView']>('/alerts/firing'),
    refetchInterval: 15_000,
  });
