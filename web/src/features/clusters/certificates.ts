import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import { requestAll } from '../../kernel/api/paging.ts';
import { request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { useCan } from '../../kernel/auth/useCan.ts';

export type CertificateView = components['schemas']['CertificateView'];
export type CertificateContent = components['schemas']['CertificateContent'];

/** How long before its end a certificate is worth a warning. */
const ENDING_MS = 30 * 24 * 60 * 60 * 1000;

const KEY = ['certificates'] as const;

/** The certificates connections may name; only someone who may add a cluster anywhere is given them. */
export function useCertificates(): UseQueryResult<CertificateView[], ApiError> {
  const { can } = useCan();
  return useQuery({
    queryKey: KEY,
    queryFn: () => requestAll<CertificateView>('/certificates'),
    enabled: can('cluster:write'),
  });
}

/** Adds a certificate, or gives the one with `id` new content. */
export function useSaveCertificate(id: string | null) {
  const qc = useQueryClient();
  return useMutation<CertificateView, ApiError, { name: string; content: CertificateContent }>({
    // Nothing keeps the private key after it was sent.
    gcTime: 0,
    mutationFn: ({ name, content }) =>
      id === null
        ? request<CertificateView>('/certificates', { method: 'POST', body: JSON.stringify({ name, ...content }) })
        : request<CertificateView>(`/certificates/${id}`, { method: 'PUT', body: JSON.stringify(content) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: KEY }),
  });
}

export function useDeleteCertificate() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request<void>(`/certificates/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: KEY }),
  });
}

export type Validity = 'Valid' | 'Ends soon' | 'Expired' | 'Unknown';

/** Whether it still works at `now`; a configured one does not say when it ends. */
export function validity(expiresAt: string | null | undefined, now: number): Validity {
  if (!expiresAt) return 'Unknown';
  const left = Date.parse(expiresAt) - now;
  if (left <= 0) return 'Expired';
  return left < ENDING_MS ? 'Ends soon' : 'Valid';
}

/** The common name of a distinguished name, or all of it when it has none. */
export function commonName(subject: string): string {
  return /(?:^|,)CN=((?:\\.|[^,\\])+)/.exec(subject)?.[1].replaceAll('\\', '') ?? subject;
}
