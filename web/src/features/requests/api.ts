import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import type { PagedView } from '../../kernel/api/paging.ts';
import { request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type RequestView = Schemas['RequestView'];
export type NewRequest = Schemas['NewRequest'];
export type RequestAnswer = Schemas['RequestAnswer'];
export type TeamRef = Schemas['TeamRef'];

const all = ['requests'] as const;

/** The caller's own requests and those they may answer, newest first. */
export function useRequests(
  open: boolean,
  page: number,
  size: number,
): UseQueryResult<PagedView<RequestView>, ApiError> {
  return useQuery({
    queryKey: [...all, 'list', open, page, size],
    queryFn: () => request<PagedView<RequestView>>(`/requests?open=${open}&page=${page}&size=${size}`),
    refetchInterval: 30_000,
    // The page before stays while the next one loads, but never the other list's rows.
    placeholderData: (prev, query) => (query?.queryKey[2] === open ? prev : undefined),
  });
}

/** One request, wherever it is in the lists: a notice links to it. */
export function useRequest(id: number | undefined): UseQueryResult<RequestView, ApiError> {
  return useQuery({
    queryKey: [...all, 'one', id],
    queryFn: () => request<RequestView>(`/requests/${id}`),
    enabled: id !== undefined,
    refetchInterval: 30_000,
  });
}

/** The caller's teams: access is asked for one of them. */
export function useMyTeams(enabled: boolean): UseQueryResult<TeamRef[], ApiError> {
  return useQuery({
    queryKey: [...all, 'teams'],
    queryFn: async () => (await request<PagedView<TeamRef>>('/requests/teams')).data,
    enabled,
  });
}

function useChange<T>(send: (body: T) => Promise<RequestView>) {
  const qc = useQueryClient();
  return useMutation<RequestView, ApiError, T>({
    mutationFn: send,
    onSuccess: (view) => qc.setQueryData([...all, 'one', view.id], view),
    // Also after a refusal: someone else may have answered first.
    onSettled: () => void qc.invalidateQueries({ queryKey: all }),
  });
}

const post = (path: string, body?: unknown) =>
  request<RequestView>(path, { method: 'POST', ...(body === undefined ? {} : { body: JSON.stringify(body) }) });

export const useAsk = () => useChange<NewRequest>((body) => post('/requests', body));

export const useAnswer = (id: number) => useChange<RequestAnswer>((body) => post(`/requests/${id}/answer`, body));

/** Gives the access a request asks for, at a team role. The approval gate can hold it. */
export const useGive = (id: number) => useChange<string>((roleId) => post(`/requests/${id}/access`, { roleId }));

export const useWithdraw = (id: number) => useChange<void>(() => post(`/requests/${id}/withdraw`));
