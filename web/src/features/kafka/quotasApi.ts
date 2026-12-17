import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';

const root = (clusterId: string) => `/clusters/${clusterId}/kafka/quotas`;

export const quotaKeys = {
  all: (c: string) => clusterKey(c, 'kafka', 'quotas'),
  list: (c: string, f: QuotaFilter) => clusterKey(c, 'kafka', 'quotas', f),
};

/** What one quota is for: a user, a client id, or an address. An empty name is the default. */
export interface QuotaPart {
  type: string;
  name: string | null;
}

export interface Quota {
  entity: QuotaPart[];
  label: string;
  /** Kafka's own key names, such as `producer_byte_rate`, with their numbers. */
  limits: Record<string, number>;
}

export interface QuotaPage {
  items: Quota[];
  truncated: boolean;
}

export interface QuotaFilter {
  type?: string;
  name?: string;
}

export interface QuotaChange {
  entity: QuotaPart[];
  set: Record<string, number>;
  remove: string[];
}

export interface QuotaPreview {
  changes: { key: string; before: number | null; after: number | null; error: string | null }[];
  affected: { label: string; key: string; before: number | null; after: number | null; from: string }[];
  /** How many entities feel the change; null when the cluster cannot say, as for a default. */
  affectedCount: number | null;
  affectedNote: string | null;
  words: string;
  lowers: boolean;
  valid: boolean;
  etag: string;
}

/** The limits Kafka knows, with how each reads. The order is the order of the form. */
export const QUOTA_KEYS = [
  { key: 'producer_byte_rate', label: 'Producer byte rate', unit: 'bytes per second' },
  { key: 'consumer_byte_rate', label: 'Consumer byte rate', unit: 'bytes per second' },
  { key: 'request_percentage', label: 'Request percentage', unit: 'percent of one request thread' },
  { key: 'controller_mutation_rate', label: 'Controller mutation rate', unit: 'mutations per second' },
  { key: 'connection_creation_rate', label: 'Connection creation rate', unit: 'connections per second' },
] as const;

export const keyLabel = (key: string): string => QUOTA_KEYS.find((k) => k.key === key)?.label ?? key;

export function useQuotas(clusterId: string, filter: QuotaFilter): UseQueryResult<QuotaPage, ApiError> {
  return useQuery({
    queryKey: quotaKeys.list(clusterId, filter),
    queryFn: () => {
      const sp = new URLSearchParams();
      if (filter.type) sp.set('type', filter.type);
      if (filter.name) sp.set('name', filter.name);
      const query = sp.toString();
      return request<QuotaPage>(`${root(clusterId)}${query ? `?${query}` : ''}`);
    },
  });
}

export function usePreviewQuota(clusterId: string) {
  return useMutation<QuotaPreview, ApiError, QuotaChange>({
    mutationFn: (body) => request(`${root(clusterId)}:preview`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

export function useApplyQuota(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<Quota, ApiError, QuotaChange & { etag: string }>({
    mutationFn: (body) => request(`${root(clusterId)}:apply`, { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: quotaKeys.all(clusterId) }),
  });
}
