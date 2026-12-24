import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { requestAll } from '../api/paging.ts';
import { request, type ApiError } from '../api/request.ts';
import { ownKey } from '../auth/api.ts';
import type { components } from '../api/schema.d.ts';

export type SavedView = components['schemas']['SavedViewView'];
export type SavedViewRequest = components['schemas']['SavedViewRequest'];

export const viewKeys = { all: [...ownKey, 'views'] as const };

/** Every view the viewer may open: their own, their teams' and everyone's. */
export function useSavedViews() {
  return useQuery<SavedView[], ApiError>({
    queryKey: viewKeys.all,
    queryFn: () => requestAll<SavedView>('/views'),
    staleTime: 60_000,
    // A browser that says it is offline still asks: a paused read would hold the page.
    networkMode: 'always',
    retry: false,
  });
}

/** What a view is, as the server takes it back. */
export function draftOf(view: SavedView): SavedViewRequest {
  const { name, page, search, tables, audience, team } = view;
  return { name, page, search, tables, audience, teamId: team?.id };
}

/** Creates a view, or changes the one `id` names. The answer is in the list before the page asks for it. */
export function useSaveView() {
  const qc = useQueryClient();
  return useMutation<SavedView, ApiError, { id?: string; draft: SavedViewRequest }>({
    mutationFn: ({ id, draft }) =>
      request<SavedView>(id ? `/views/${id}` : '/views', { method: id ? 'PUT' : 'POST', body: JSON.stringify(draft) }),
    onSuccess: (saved) => {
      qc.setQueryData<SavedView[]>(viewKeys.all, (views = []) =>
        [...views.filter((view) => view.id !== saved.id), saved].sort(
          (a, b) => Number(b.mine) - Number(a.mine) || a.name.localeCompare(b.name),
        ),
      );
      void qc.invalidateQueries({ queryKey: viewKeys.all });
    },
  });
}

export function useDeleteView() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request<void>(`/views/${id}`, { method: 'DELETE' }),
    onSuccess: (_, id) => {
      qc.setQueryData<SavedView[]>(viewKeys.all, (views = []) => views.filter((view) => view.id !== id));
      void qc.invalidateQueries({ queryKey: viewKeys.all });
    },
  });
}
