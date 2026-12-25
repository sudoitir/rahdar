import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { requestAll } from '../../kernel/api/paging.ts';
import { ApiError, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { serviceAccountsKey, type ServiceAccountView } from '../security/index.ts';

type Schemas = components['schemas'];

export type CreateTokenRequest = Schemas['CreateTokenRequest'];
export type CreatedTokenView = Schemas['CreatedTokenView'];
export type TokenGrantRequest = Schemas['TokenGrantRequest'];
export type TokenView = Schemas['TokenView'];
export type TokenPolicyView = Schemas['TokenPolicyView'];
export type UsageView = Schemas['UsageView'];
export type McpToolView = Schemas['McpToolView'];

/** Whose keys a panel is about: the signed-in user's own, or a service account's. */
export type KeyOwner = Pick<ServiceAccountView, 'id' | 'name'>;

const keysPath = (account?: KeyOwner) => (account ? `/tokens/service-accounts/${account.id}` : '/tokens');

export type UsagePeriod = 1 | 7 | 30;

export const keys = {
  tokens: ['tokens'] as const,
  accountTokens: (accountId: string) => ['tokens', 'service-accounts', accountId] as const,
  adminTokens: ['tokens', 'admin'] as const,
  policy: ['tokens', 'policy'] as const,
  mcpTools: ['mcp', 'tools'] as const,
  usage: (scope: 'own' | 'admin', tokenId: string, days: UsagePeriod) => ['tokens', 'usage', scope, tokenId, days],
};

export function useTokens(account?: KeyOwner): UseQueryResult<TokenView[], ApiError> {
  return useQuery({
    queryKey: account ? keys.accountTokens(account.id) : keys.tokens,
    queryFn: () => requestAll<TokenView>(keysPath(account)),
  });
}

/** Every user's tokens, for holders of `token:admin`. */
export function useAdminTokens(): UseQueryResult<TokenView[], ApiError> {
  return useQuery({
    queryKey: keys.adminTokens,
    queryFn: () => requestAll<TokenView>('/admin/tokens'),
  });
}

export function useTokenPolicy(): UseQueryResult<TokenPolicyView, ApiError> {
  return useQuery({
    queryKey: keys.policy,
    queryFn: () => request<TokenPolicyView>('/tokens/policy'),
  });
}

/** The MCP tools a key can be restricted to; `null` when the MCP server is disabled on this installation. */
export function useMcpTools(): UseQueryResult<McpToolView[] | null, ApiError> {
  return useQuery({
    queryKey: keys.mcpTools,
    queryFn: async () => {
      try {
        return await requestAll<McpToolView>('/mcp/tools');
      } catch (e) {
        if (e instanceof ApiError && e.status === 404) {
          return null;
        }
        throw e;
      }
    },
  });
}

export function useTokenUsage(
  scope: 'own' | 'admin',
  tokenId: string,
  days: UsagePeriod,
  account?: KeyOwner,
): UseQueryResult<UsageView, ApiError> {
  const base = scope === 'admin' ? '/admin/tokens' : keysPath(account);
  return useQuery({
    queryKey: keys.usage(scope, tokenId, days),
    queryFn: () => request<UsageView>(`${base}/${tokenId}/usage?days=${days}`),
  });
}

export function useCreateToken(account?: KeyOwner) {
  const qc = useQueryClient();
  return useMutation<CreatedTokenView, ApiError, CreateTokenRequest>({
    // The answer holds the secret: it goes with the dialog that shows it.
    gcTime: 0,
    mutationFn: (body) =>
      request<CreatedTokenView>(keysPath(account), {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.tokens }),
  });
}

export function useRotateToken(account?: KeyOwner) {
  const qc = useQueryClient();
  return useMutation<CreatedTokenView, ApiError, string>({
    // The answer holds the secret: it goes with the dialog that shows it.
    gcTime: 0,
    mutationFn: (tokenId) => request<CreatedTokenView>(`${keysPath(account)}/${tokenId}/rotate`, { method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.tokens }),
  });
}

export function useRevokeToken(account?: KeyOwner) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (tokenId) => request<void>(`${keysPath(account)}/${tokenId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.tokens }),
  });
}

/** An administrator revokes any user's token. */
export function useAdminRevokeToken() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (tokenId) => request<void>(`/admin/tokens/${tokenId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.tokens }),
  });
}

export function useCreateServiceAccount() {
  const qc = useQueryClient();
  return useMutation<ServiceAccountView, ApiError, string>({
    mutationFn: (name) =>
      request<ServiceAccountView>('/service-accounts', { method: 'POST', body: JSON.stringify({ name }) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: serviceAccountsKey }),
  });
}
