import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import { requestAll } from '../../kernel/api/paging.ts';
import { ApiError, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type PluginsView = Schemas['PluginsView'];
export type PluginView = Schemas['PluginView'];
export type PluginInfoView = Schemas['PluginInfoView'];
export type PluginLicenseView = Schemas['PluginLicenseView'];
export type PluginPlanView = Schemas['PluginPlanView'];
export type PluginUploadView = Schemas['PluginUploadView'];
export type PluginViolationView = Schemas['PluginViolationView'];
export type PluginPurgePlanView = Schemas['PluginPurgePlanView'];
export type PluginRemovalView = Schemas['PluginRemovalView'];
export type PluginApprovalsView = Schemas['PluginApprovalsView'];
export type AuditOutlook = Schemas['AuditOutlook'];
export type AuditHandOverView = Schemas['AuditHandOverView'];
export type PluginUpdateView = Schemas['PluginUpdateView'];
export type PluginInstallerView = Schemas['PluginInstallerView'];
export type PluginTrustView = Schemas['PluginTrustView'];
export type TrustedKeysView = Schemas['TrustedKeysView'];
export type TrustedKeyView = Schemas['TrustedKeyView'];
export type AddKeyRequest = Schemas['AddKeyRequest'];
export type RahdarRestartView = Schemas['RahdarRestartView'];
export type AuditEventView = Schemas['AuditEventView'];

const BASE = '/admin/plugins';

export const keys = {
  all: ['plugins'] as const,
  list: ['plugins', 'list'] as const,
  one: (id: string) => ['plugins', 'one', id] as const,
  history: (id: string) => ['plugins', 'history', id] as const,
  upload: (sha: string) => ['plugins', 'upload', sha] as const,
  installers: ['plugins', 'installers'] as const,
  trust: ['plugins', 'trust'] as const,
};

/** Every problem from these endpoints lists its reasons; this reads them back out. */
export function violationsOf(error: unknown): PluginViolationView[] {
  if (!(error instanceof ApiError)) return [];
  const listed = error.problem.violations;
  return Array.isArray(listed) ? (listed as PluginViolationView[]) : [];
}

/** Something is changing right now: watch it closely. */
function busy(view: PluginsView | undefined): boolean {
  return !!view && (view.restart.restarting || view.plugins.some((p) => p.status === 'activating'));
}

const FAST_MS = 1_000;
const QUIET_MS = 30_000;

/**
 * How soon to ask for the inventory again. While something is changing (a plugin activating or Rahdar
 * restarting) it is every second, and a failed poll is then expected. A refusal for lack of the
 * permission is final, so it stops polling. Any other failure backs off from one second to the quiet
 * interval, by the failures in a row, so a server that stays down is not asked every second.
 */
export function pollInterval(state: {
  data: PluginsView | undefined;
  error: ApiError | null;
  fetchFailureCount: number;
}): number | false {
  const { data, error, fetchFailureCount } = state;
  if (error?.status === 403) return false;
  if (busy(data)) return FAST_MS;
  if (error) return Math.min(FAST_MS * 2 ** fetchFailureCount, QUIET_MS);
  return QUIET_MS;
}

/**
 * The inventory. Polled every second while a plugin is activating or Rahdar is restarting, and
 * every 30 seconds otherwise (design.md §8: progress is polled, not streamed); see {@link pollInterval}
 * for failures.
 */
export function usePlugins(): UseQueryResult<PluginsView, ApiError> {
  return useQuery({
    queryKey: keys.list,
    queryFn: () => request<PluginsView>(BASE),
    refetchInterval: (query) => pollInterval(query.state),
    retry: (count, error) => error.status !== 403 && count < 3,
  });
}

export function usePluginHistory(id: string | undefined): UseQueryResult<AuditEventView[], ApiError> {
  return useQuery({
    queryKey: keys.history(id ?? ''),
    queryFn: () => requestAll<AuditEventView>(`${BASE}/${encodeURIComponent(id!)}/history`),
    enabled: !!id,
  });
}

export function usePurgePlan(id: string | undefined, enabled: boolean): UseQueryResult<PluginPurgePlanView, ApiError> {
  return useQuery({
    queryKey: [...keys.one(id ?? ''), 'purge-plan'],
    queryFn: () =>
      request<PluginPurgePlanView>(`${BASE}/${encodeURIComponent(id!)}/purge?dryRun=true`, { method: 'POST' }),
    enabled: !!id && enabled,
  });
}

/** What follows for approvals and the audit trail when the plugin is stopped; each is empty when it is not about that. */
export function useRemoval(
  id: string | undefined,
  { cascade, uninstall }: { cascade: boolean; uninstall: boolean },
  enabled: boolean,
): UseQueryResult<PluginRemovalView, ApiError> {
  return useQuery({
    queryKey: [...keys.one(id ?? ''), 'removal', cascade, uninstall],
    queryFn: () =>
      request<PluginRemovalView>(`${BASE}/${encodeURIComponent(id!)}/removal${lifecycleQuery({ cascade, uninstall })}`),
    enabled: !!id && enabled,
    // It is read right before the plugin is stopped, so nothing older will do.
    staleTime: 0,
    gcTime: 0,
  });
}

const HAND_OVERS = '/audit-hand-overs';

/** The hand-over of the plugin's audit records; nothing for a plugin that keeps none. It is followed while it runs. */
export function useHandOver(
  id: string | undefined,
  enabled: boolean,
): UseQueryResult<AuditHandOverView | null, ApiError> {
  return useQuery({
    queryKey: [...keys.one(id ?? ''), 'audit-hand-over'],
    queryFn: async () =>
      (await requestAll<AuditHandOverView>(HAND_OVERS)).find((handOver) => handOver.pluginId === id) ?? null,
    enabled: !!id && enabled,
    refetchInterval: ({ state }) => (state.data?.startedAt && !state.data.doneAt ? 5000 : false),
  });
}

export function useStartHandOver() {
  return useInvalidating((id: string) =>
    request<AuditHandOverView>(`${HAND_OVERS}/${encodeURIComponent(id)}/start`, { method: 'POST' }),
  );
}

export function useGiveUpHandOver() {
  return useInvalidating((id: string) =>
    request<void>(`${HAND_OVERS}/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  );
}

export function useInstallers(enabled: boolean): UseQueryResult<PluginInstallerView[], ApiError> {
  return useQuery({
    queryKey: keys.installers,
    queryFn: () => requestAll<PluginInstallerView>(`${BASE}/installers`),
    enabled,
  });
}

export function useTrustedKeys(enabled: boolean): UseQueryResult<TrustedKeysView, ApiError> {
  return useQuery({
    queryKey: keys.trust,
    queryFn: () => request<TrustedKeysView>(`${BASE}/keys`),
    enabled,
  });
}

/** What the installer is asked to confirm before a plan is activated; the server enforces it. */
const acknowledged = (acknowledge: boolean | undefined) => (acknowledge ? '?acknowledge=true' : '');

function useInvalidating<TVars, TResult>(fn: (vars: TVars) => Promise<TResult>) {
  const qc = useQueryClient();
  return useMutation<TResult, ApiError, TVars>({
    mutationFn: fn,
    onSettled: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

/** Sends the jar as the raw request body; the server validates it before storing anything. */
export function useUpload() {
  return useInvalidating((file: File) =>
    request<PluginUploadView>(`${BASE}/upload`, {
      method: 'PUT',
      body: file,
      headers: { 'content-type': 'application/octet-stream' },
    }),
  );
}

export function useDownloadUpdate() {
  return useInvalidating((id: string) =>
    request<PluginUploadView>(`${BASE}/${encodeURIComponent(id)}/download-update`, { method: 'POST' }),
  );
}

export function useCheckUpdates() {
  return useMutation<PluginUpdateView[], ApiError, void>({
    mutationFn: () => request<PluginUpdateView[]>(`${BASE}/check-updates`, { method: 'POST' }),
  });
}

export function useDiscardUpload() {
  return useInvalidating((sha: string) => request<void>(`${BASE}/uploads/${sha}`, { method: 'DELETE' }));
}

export function useActivateUpload() {
  return useInvalidating(({ sha, acknowledge }: { sha: string; acknowledge: boolean }) =>
    request<PluginPlanView>(`${BASE}/uploads/${sha}/activate${acknowledged(acknowledge)}`, { method: 'POST' }),
  );
}

export type LifecycleAction = 'enable' | 'rollback' | 'disable' | 'uninstall';

function lifecycleQuery(flags: Record<string, boolean | undefined>): string {
  const query = new URLSearchParams();
  for (const [name, on] of Object.entries(flags)) {
    if (on) query.set(name, 'true');
  }
  return query.size > 0 ? `?${query}` : '';
}

/**
 * Enable, roll back, disable or uninstall; `cascade` also disables the plugins that require it,
 * `acknowledge` confirms what an enable or rollback needs confirmed (the server says what), and
 * `acceptUnheld` that changes run without the approval the plugin asks for now, and `acceptAudit` that what
 * moves or ends of its audit records does so for good.
 */
export function useLifecycle() {
  return useInvalidating(
    ({
      id,
      action,
      cascade,
      acknowledge,
      acceptUnheld,
      acceptAudit,
    }: {
      id: string;
      action: LifecycleAction;
      cascade?: boolean;
      acknowledge?: boolean;
      acceptUnheld?: boolean;
      acceptAudit?: boolean;
    }) =>
      request<PluginPlanView | undefined>(
        `${BASE}/${encodeURIComponent(id)}/${action}${lifecycleQuery({ cascade, acceptUnheld, acceptAudit, acknowledge })}`,
        { method: 'POST' },
      ),
  );
}

export function usePurge() {
  return useInvalidating((id: string) =>
    request<PluginPurgePlanView>(`${BASE}/${encodeURIComponent(id)}/purge?dryRun=false`, { method: 'POST' }),
  );
}

export function useRestartRahdar() {
  return useInvalidating(() => request<void>(`${BASE}/restart`, { method: 'POST' }));
}

export function useGrantInstaller() {
  return useInvalidating((username: string) =>
    request<void>(`${BASE}/installers`, { method: 'POST', body: JSON.stringify({ username }) }),
  );
}

export function useRevokeInstaller() {
  return useInvalidating((userId: string) => request<void>(`${BASE}/installers/${userId}`, { method: 'DELETE' }));
}

export function useAddKey() {
  return useInvalidating((body: AddKeyRequest) =>
    request<TrustedKeyView>(`${BASE}/keys`, { method: 'POST', body: JSON.stringify(body) }),
  );
}

export function useRemoveKey() {
  return useInvalidating((fingerprint: string) =>
    request<void>(`${BASE}/keys/${encodeURIComponent(fingerprint)}`, { method: 'DELETE' }),
  );
}

export function useTrustPolicy() {
  return useInvalidating((allowUnverified: boolean) =>
    request<void>(`${BASE}/trust-policy`, { method: 'PUT', body: JSON.stringify({ allowUnverified }) }),
  );
}

/** Sends the license file as the raw request body. Rahdar stores it as is; the plugin judges it. */
export function useUploadLicense() {
  return useInvalidating(({ id, file }: { id: string; file: File }) =>
    request<PluginLicenseView>(`${BASE}/${encodeURIComponent(id)}/license`, {
      method: 'PUT',
      body: file,
      headers: { 'content-type': 'application/octet-stream' },
    }),
  );
}

export function useRemoveLicense() {
  return useInvalidating((id: string) =>
    request<void>(`${BASE}/${encodeURIComponent(id)}/license`, { method: 'DELETE' }),
  );
}
