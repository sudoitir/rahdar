import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import type { CursorPage } from '../../kernel/api/paging.ts';
import { heldOperationsKey, request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { keys, type NotificationChannelView } from './api.ts';

type Schemas = components['schemas'];

export type NoticeRoute = Schemas['ApprovalNoticeRouteView'];
export type RouteBody = Schemas['ApprovalNoticeRouteRequest'];
export type NoticeEvent = NoticeRoute['events'][number];

/** Under the channels: a channel that is deleted takes its route with it. */
const routesKey = [...keys.channels, 'approval-notices'] as const;

/** What each channel is told about approval requests. A channel that is not among them is told nothing. */
export const useNoticeRoutes = () =>
  useQuery<NoticeRoute[], ApiError>({
    queryKey: routesKey,
    // At most one for each channel, always in one page.
    queryFn: () => request<CursorPage<NoticeRoute>>('/approval-notice-routes').then((page) => page.data),
  });

const pathOf = (channelId: string) => `/approval-notice-routes/${encodeURIComponent(channelId)}`;

function useRefreshRoutes() {
  const qc = useQueryClient();
  return () => {
    for (const queryKey of [routesKey, heldOperationsKey]) void qc.invalidateQueries({ queryKey });
  };
}

/** Says what a channel is told. It can be held for a second person, thrown like any held operation. */
export function useSetRoute() {
  const refresh = useRefreshRoutes();
  return useMutation<NoticeRoute, ApiError, { channelId: string; body: RouteBody }>({
    mutationFn: ({ channelId, body }) => request(pathOf(channelId), { method: 'PUT', body: JSON.stringify(body) }),
    onSettled: refresh,
  });
}

export function useDeleteRoute() {
  const refresh = useRefreshRoutes();
  return useMutation<void, ApiError, string>({
    mutationFn: (channelId) => request(pathOf(channelId), { method: 'DELETE' }),
    onSettled: refresh,
  });
}

/** A channel with what it is told, if anything. */
export interface Told {
  channel: Pick<NotificationChannelView, 'id' | 'name' | 'kind' | 'enabled'>;
  route?: NoticeRoute;
}

/** One row for each channel, the ones that are told something first. */
export function toldRows(channels: readonly NotificationChannelView[], routes: readonly NoticeRoute[]): Told[] {
  const byChannel = new Map(routes.map((route) => [route.channelId, route]));
  return channels
    .map((channel) => ({ channel, route: byChannel.get(channel.id) }))
    .sort(
      (a, b) =>
        Number(b.route !== undefined) - Number(a.route !== undefined) || a.channel.name.localeCompare(b.channel.name),
    );
}

/** What can be told, in the order it happens; each completes "When a request". */
export const EVENTS: readonly { value: NoticeEvent; label: string }[] = [
  { value: 'REQUESTED', label: 'Waits for a decision' },
  { value: 'APPROVED', label: 'Is approved' },
  { value: 'REJECTED', label: 'Is rejected' },
  { value: 'CANCELLED', label: 'Is cancelled' },
  { value: 'EXPIRED', label: 'Expires undecided' },
  { value: 'SUCCEEDED', label: 'Is carried out' },
  { value: 'FAILED', label: 'Fails when it runs' },
  { value: 'REFUSED', label: 'Is approved but not run' },
  { value: 'OUTCOME_UNKNOWN', label: 'Ends with an unknown outcome' },
];

/** What somebody has to act on: a new route starts with these. */
export const URGENT: readonly NoticeEvent[] = ['REQUESTED', 'EXPIRED', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN'];

const lower = (label: string, i: number) => (i === 0 ? label : label.charAt(0).toLowerCase() + label.slice(1));

export function eventsText(events: readonly NoticeEvent[]): string {
  if (events.length === EVENTS.length) return 'Changes in any way';
  const labels = EVENTS.filter(({ value }) => events.includes(value)).map(({ label }) => label);
  // Two fit beside the other columns; of more, the first says the most and the rest are in the dialog.
  const most = labels.length > 2 ? 1 : labels.length;
  const more = labels.length - most;
  const named = labels
    .slice(0, most)
    .map((label, i) => lower(label, i))
    .join(', ');
  return more > 0 ? `${named} and ${more} more` : named;
}

export const contentText = (content: NoticeRoute['content']) =>
  content === 'SUMMARY' ? 'What is asked, by whom and where' : 'Only that there is a request';

/** Whether the channel is told now, in words, and how much attention that needs. */
export function stateOf({ channel, route }: Told): { word: string; more?: string; tone?: 'warning' } {
  if (!route) return { word: 'Told nothing' };
  if (!channel.enabled) return { word: 'Channel is off', more: 'It is told nothing.', tone: 'warning' };
  const plugin = route.standsAsideFor ?? 'the plugin';
  switch (route.state) {
    case 'WAITING':
      return { word: 'Waiting', more: `Starts once ${plugin} is disabled.` };
    case 'STANDS_ASIDE':
      return { word: 'Silent', more: `${plugin} tells it while it decides.` };
    case 'PLUGIN_NOT_RUNNING':
      return { word: 'Nobody tells it', more: `${plugin} should, and is not running.`, tone: 'warning' };
    default:
      return route.alsoToldBy
        ? { word: 'Probably told twice', more: `${route.alsoToldBy} tells it too.`, tone: 'warning' }
        : { word: 'Told' };
  }
}

const limited = (route: NoticeRoute) => route.environmentIds.length > 0 || route.clusterIds.length > 0;

/**
 * What nobody would hear about, although channels are told something. A request for the whole installation, such as a
 * change of roles, reaches only a route without limits. A plugin that decides tells channels itself, so nothing is said
 * about what is silent for it.
 */
export function unheard(routes: readonly NoticeRoute[]): 'every' | 'installation' | null {
  if (routes.length === 0 || routes.some((route) => route.standsAsideFor && route.state !== 'SENDING')) return null;
  const waiting = routes.filter((route) => route.channelEnabled && route.events.includes('REQUESTED'));
  if (waiting.length === 0) return 'every';
  return waiting.every(limited) ? 'installation' : null;
}
