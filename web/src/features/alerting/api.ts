import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { type HistoryPage, requestAll } from '../../kernel/api/paging.ts';
import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { useCan } from '../../kernel/auth/useCan.ts';

type Schemas = components['schemas'];

export type AlertFiringView = Schemas['AlertFiringView'];
export type AlertWeekView = Schemas['AlertWeekView'];
export type AlertWeekRow = Schemas['AlertWeekRow'];
export type AlertDetailView = Schemas['AlertDetailView'];
export type AuditEventView = Schemas['AuditEventView'];
export type BrokerEventView = Schemas['BrokerEventView'];
export type MaintenanceView = Schemas['MaintenanceView'];
export type MaintenanceRequest = Schemas['MaintenanceRequest'];
export type AlertRuleRequest = Schemas['AlertRuleRequest'];
export type AlertRuleView = Schemas['AlertRuleView'];
export type PluginMetricView = Schemas['PluginMetricView'];
export type ClusterFiringCountView = Schemas['ClusterFiringCountView'];
export type NotificationChannelRequest = Schemas['NotificationChannelRequest'];
export type NotificationChannelView = Schemas['NotificationChannelView'];
export type ChannelHealthView = Schemas['ChannelHealthView'];
export type AlertDeliveryView = Schemas['AlertDeliveryView'];
export type ChannelTestRequest = Schemas['ChannelTestRequest'];
export type ChannelTestResultView = Schemas['ChannelTestResultView'];

/** Which alerts of the history: the ones that were firing at some moment between the two instants. */
export interface AlertHistoryTime {
  from?: string;
  to?: string;
}

export const keys = {
  alertFiring: (id: string) => clusterKey(id, 'alerts', 'firing'),
  alertHistory: (id: string, page: number, size: number, time: AlertHistoryTime) =>
    clusterKey(id, 'alerts', 'history', page, size, time.from ?? '', time.to ?? ''),
  maintenance: (id: string) => clusterKey(id, 'alerts', 'maintenance'),
  alertRules: (id: string) => clusterKey(id, 'alerts', 'rules'),
  pluginMetrics: (id: string) => clusterKey(id, 'alerts', 'plugin-metrics'),
  channels: ['channels'] as const,
  deliveries: (channelId: string) => ['channels', channelId, 'deliveries'] as const,
  alert: (seq: number) => ['alerts', 'one', seq] as const,
  firingCounts: ['alerts', 'firing', 'counts'] as const,
  firingAcross: (cluster: string | undefined, page: number, size: number) =>
    ['alerts', 'firing', 'across', cluster ?? null, page, size] as const,
};

/** One alert, by its number. Read again while it fires; the stream tells of an answer on the cluster's own screens only. */
export function useAlert(seq: number): UseQueryResult<AlertDetailView, ApiError> {
  return useQuery({
    queryKey: keys.alert(seq),
    queryFn: () => request<AlertDetailView>(`/alerts/${seq}`),
    refetchInterval: (query) => (query.state.data?.alert.resolvedAt ? false : 15_000),
    retry: (count, error) => error.status !== 404 && error.status !== 403 && count < 2,
  });
}

/** An answer to an alert: who has it, that nobody has it, or a note. Each returns the alert as it then is. */
export type AlertAnswer = { kind: 'acknowledge'; note?: string } | { kind: 'release' } | { kind: 'note'; text: string };

export function useAnswerAlert(seq: number) {
  const qc = useQueryClient();
  return useMutation<AlertDetailView, ApiError, AlertAnswer>({
    mutationFn: (answer) => {
      if (answer.kind === 'release') return request(`/alerts/${seq}/acknowledgement`, { method: 'DELETE' });
      if (answer.kind === 'note') {
        return request(`/alerts/${seq}/notes`, { method: 'POST', body: JSON.stringify({ text: answer.text }) });
      }
      return request(`/alerts/${seq}/acknowledgement`, { method: 'POST', body: JSON.stringify({ note: answer.note }) });
    },
    // A refusal may mean that the alert has ended meanwhile: the page then shows it as it is.
    onError: () => qc.invalidateQueries({ queryKey: keys.alert(seq) }),
    onSuccess: (alert) => {
      qc.setQueryData(keys.alert(seq), alert);
      void qc.invalidateQueries({ queryKey: ['alerts', 'firing'] });
      if (alert.alert.clusterId) void qc.invalidateQueries({ queryKey: clusterKey(alert.alert.clusterId, 'alerts') });
    },
  });
}

/** The windows that are open or planned, and those that ended in the last week. */
export function useMaintenance(clusterId: string): UseQueryResult<MaintenanceView[], ApiError> {
  return useQuery({
    queryKey: keys.maintenance(clusterId),
    queryFn: () => requestAll<MaintenanceView>(`/clusters/${clusterId}/maintenance`),
    refetchInterval: 60_000,
  });
}

export function useStartMaintenance(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<MaintenanceView, ApiError, MaintenanceRequest>({
    mutationFn: (body) =>
      request<MaintenanceView>(`/clusters/${clusterId}/maintenance`, { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.maintenance(clusterId) }),
  });
}

export function useEndMaintenance(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request<void>(`/clusters/${clusterId}/maintenance/${id}`, { method: 'DELETE' }),
    onSettled: () => qc.invalidateQueries({ queryKey: keys.maintenance(clusterId) }),
  });
}

/** The most changes and events of each kind the alert's timeline reads. */
export const AROUND = 50;

/** The audited changes on the cluster between two times: 403 and 404 say that this viewer, or this Rahdar, has none. */
export function useChangesAround(
  clusterId: string | undefined,
  from: string,
  to: string,
  live: boolean,
): UseQueryResult<HistoryPage<AuditEventView>, ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'audit', 'around', from, to],
    queryFn: () =>
      request<HistoryPage<AuditEventView>>(
        `/clusters/${clusterId}/audit?${new URLSearchParams({ from, to, size: String(AROUND) }).toString()}`,
      ),
    enabled: clusterId !== undefined,
    refetchInterval: live ? 15_000 : false,
    retry: false,
  });
}

export function useEventsAround(
  clusterId: string | undefined,
  from: string,
  to: string,
  live: boolean,
): UseQueryResult<Schemas['BrokerEventPageView'], ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'events', 'around', from, to],
    queryFn: () =>
      request<Schemas['BrokerEventPageView']>(
        `/clusters/${clusterId}/events?${new URLSearchParams({ from, to, size: String(AROUND) }).toString()}`,
      ),
    enabled: clusterId !== undefined,
    refetchInterval: live ? 15_000 : false,
    retry: false,
  });
}

export function useAlertRules(clusterId: string): UseQueryResult<AlertRuleView[], ApiError> {
  return useQuery({
    queryKey: keys.alertRules(clusterId),
    queryFn: () => requestAll<AlertRuleView>(`/clusters/${clusterId}/alerts/rules`),
  });
}

/** The metrics running plugins publish, which a threshold rule may watch (ADR-0113). */
export function usePluginMetrics(clusterId: string): UseQueryResult<PluginMetricView[], ApiError> {
  return useQuery({
    queryKey: keys.pluginMetrics(clusterId),
    queryFn: () => requestAll<PluginMetricView>(`/clusters/${clusterId}/alerts/plugin-metrics`),
  });
}

export function useCreateAlertRule(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<AlertRuleView, ApiError, AlertRuleRequest>({
    mutationFn: (body) =>
      request<AlertRuleView>(`/clusters/${clusterId}/alerts/rules`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.alertRules(clusterId) }),
  });
}

export function useUpdateAlertRule(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<AlertRuleView, ApiError, { ruleId: string; body: AlertRuleRequest }>({
    mutationFn: ({ ruleId, body }) =>
      request<AlertRuleView>(`/clusters/${clusterId}/alerts/rules/${ruleId}`, {
        method: 'PUT',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.alertRules(clusterId) }),
  });
}

export function useDeleteAlertRule(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (ruleId) =>
      request<void>(`/clusters/${clusterId}/alerts/rules/${ruleId}`, {
        method: 'DELETE',
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.alertRules(clusterId) }),
  });
}

/** Waits for the caller's access to this cluster, so someone who holds nothing on alerts here (a team member) gets none, and no refused request. */
export function useFiringAlerts(clusterId: string): UseQueryResult<AlertFiringView[], ApiError> {
  const { reach } = useCan();
  return useQuery({
    queryKey: keys.alertFiring(clusterId),
    queryFn: () => requestAll<AlertFiringView>(`/clusters/${clusterId}/alerts/firing`),
    refetchInterval: 15_000,
    enabled: ['grant', 'teams'].includes(reach('alert:read', clusterId)),
  });
}

export function useAlertHistory(
  clusterId: string,
  page: number,
  size: number,
  time: AlertHistoryTime = {},
): UseQueryResult<HistoryPage<AlertFiringView>, ApiError> {
  return useQuery({
    queryKey: keys.alertHistory(clusterId, page, size, time),
    queryFn: () => {
      const query = new URLSearchParams({ page: String(page), size: String(size) });
      if (time.from) query.set('from', time.from);
      if (time.to) query.set('to', time.to);
      return request<HistoryPage<AlertFiringView>>(`/clusters/${clusterId}/alerts/history?${query}`);
    },
    placeholderData: (prev) => prev,
  });
}

/** Cross-cluster open-firing counts for the shell badge — polled, since the SSE stream is per-cluster. */
export function useFiringCounts(enabled = true): UseQueryResult<ClusterFiringCountView[], ApiError> {
  return useQuery({
    queryKey: keys.firingCounts,
    queryFn: () => requestAll<ClusterFiringCountView>('/alerts/firing/counts'),
    refetchInterval: 30_000,
    enabled,
  });
}

/**
 * The open firings across every cluster the caller may read alerts on, and the installation's for a global grant,
 * newest first, a page at a time (the estate's Alerts page). Polled like the counts: the stream is per cluster.
 */
export function useFiringAcross(
  cluster: string | undefined,
  page: number,
  size: number,
): UseQueryResult<HistoryPage<AlertFiringView>, ApiError> {
  const params = new URLSearchParams({ page: String(page), size: String(size) });
  if (cluster) params.set('cluster', cluster);
  return useQuery({
    queryKey: keys.firingAcross(cluster, page, size),
    queryFn: () => request<HistoryPage<AlertFiringView>>(`/alerts/firing?${params.toString()}`),
    refetchInterval: 30_000,
    placeholderData: (prev) => prev,
  });
}

/** The last seven days of alerts beside the seven before, over every cluster the caller may read alerts on. */
export function useAlertWeek(): UseQueryResult<AlertWeekView, ApiError> {
  return useQuery({
    queryKey: ['alerts', 'week'],
    queryFn: () => request<AlertWeekView>('/alerts/week'),
    staleTime: 5 * 60_000,
    refetchInterval: 5 * 60_000,
  });
}

export function useNotificationChannels(): UseQueryResult<NotificationChannelView[], ApiError> {
  return useQuery({
    queryKey: keys.channels,
    queryFn: () => requestAll<NotificationChannelView>('/channels'),
  });
}

/** Reads the channels again and answers with them, for a form whose channel was changed meanwhile. */
export function useReadChannelsAgain(): () => Promise<NotificationChannelView[]> {
  const qc = useQueryClient();
  return () =>
    qc.fetchQuery({
      queryKey: keys.channels,
      queryFn: () => requestAll<NotificationChannelView>('/channels'),
      staleTime: 0,
    });
}

export function useCreateNotificationChannel() {
  const qc = useQueryClient();
  return useMutation<NotificationChannelView, ApiError, NotificationChannelRequest>({
    mutationFn: (body) =>
      request<NotificationChannelView>('/channels', {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.channels }),
  });
}

export function useUpdateNotificationChannel() {
  const qc = useQueryClient();
  return useMutation<NotificationChannelView, ApiError, { channelId: string; body: NotificationChannelRequest }>({
    mutationFn: ({ channelId, body }) =>
      request<NotificationChannelView>(`/channels/${channelId}`, {
        method: 'PUT',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.channels }),
  });
}

export function useDeleteNotificationChannel() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (channelId) => request<void>(`/channels/${channelId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.channels }),
  });
}

/** Tests a saved channel. A failed test is a result (200), not an error. */
export function useTestNotificationChannel() {
  const qc = useQueryClient();
  return useMutation<ChannelTestResultView, ApiError, string>({
    mutationFn: (channelId) => request<ChannelTestResultView>(`/channels/${channelId}/test`, { method: 'POST' }),
    onSettled: () => qc.invalidateQueries({ queryKey: keys.channels }),
  });
}

/** Tests a configuration before it is saved; a blank secret with a channel id uses the stored one. */
export function useTestChannelConfig() {
  return useMutation<ChannelTestResultView, ApiError, ChannelTestRequest>({
    mutationFn: (body) =>
      request<ChannelTestResultView>('/channels/test', {
        method: 'POST',
        body: JSON.stringify(body),
      }),
  });
}

export function useChannelDeliveries(channelId: string | null): UseQueryResult<AlertDeliveryView[], ApiError> {
  return useQuery({
    queryKey: keys.deliveries(channelId ?? ''),
    queryFn: () => requestAll<AlertDeliveryView>(`/channels/${channelId}/deliveries`),
    enabled: channelId !== null,
    refetchInterval: 10_000,
  });
}

export function useRetryDelivery(channelId: string) {
  const qc = useQueryClient();
  return useMutation<AlertDeliveryView, ApiError, number>({
    mutationFn: (seq) =>
      request<AlertDeliveryView>(`/channels/${channelId}/deliveries/${seq}/retry`, { method: 'POST' }),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: keys.deliveries(channelId) });
      void qc.invalidateQueries({ queryKey: keys.channels });
    },
  });
}
