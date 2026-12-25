import type { components } from '../kernel/api/schema.d.ts';

type Schemas = components['schemas'];
type Kind = Schemas['PluginClusterKindView'];
type Field = Schemas['PluginClusterFieldView'];
type Detail = Schemas['PluginClusterDetail'];

export const NOTES_ID = '0199c0de-0000-7000-8000-000000000001';

export const field = (over: Partial<Field> & Pick<Field, 'name' | 'label'>): Field => ({
  type: 'text',
  required: false,
  secret: false,
  options: [],
  defaultValue: null,
  help: null,
  showWhen: null,
  ...over,
});

/** A kind of cluster as a plugin declares one: an address, some fields and two sign-ins. */
export const NOTES_KIND: Kind = {
  kind: 'acme-notes:service',
  pluginId: 'acme-notes',
  label: 'Notes service',
  labelPlural: 'Notes services',
  description: 'The Acme notes API',
  registration: 'fields',
  tls: false,
  auth: [
    { type: 'none', fields: [] },
    {
      type: 'oauth2-client-credentials',
      fields: [
        field({ name: 'auth.tokenUrl', label: 'Token address', type: 'url', required: true }),
        field({ name: 'auth.clientId', label: 'Client ID', required: true }),
        field({ name: 'auth.clientSecret', label: 'Client secret', required: true, secret: true }),
      ],
    },
  ],
  fields: [
    field({ name: 'address', label: 'Base URL', type: 'url', required: true }),
    field({ name: 'timeout', label: 'Timeout', type: 'duration', defaultValue: 'PT30S' }),
    field({ name: 'archive', label: 'Read the archive', type: 'boolean' }),
    field({
      name: 'archiveKey',
      label: 'Archive key',
      secret: true,
      showWhen: { field: 'archive', value: true },
    }),
  ],
};

export function notesDetail(over: Partial<Detail> = {}, summary: Partial<Detail['summary']> = {}): Detail {
  return {
    summary: {
      id: NOTES_ID,
      name: 'invoices-notes',
      description: null,
      kind: NOTES_KIND.kind,
      kindLabel: NOTES_KIND.label,
      pluginId: NOTES_KIND.pluginId,
      pluginState: 'RUNNING',
      environmentId: null,
      health: 'OK',
      cause: null,
      version: '4.2.0',
      observedAt: '2026-12-25T12:00:00Z',
      lastOkAt: '2026-12-25T12:00:00Z',
      updatedAt: '2026-12-25T10:00:00Z',
      ...summary,
    },
    revision: 3,
    authType: 'oauth2-client-credentials',
    config: {
      address: 'https://notes.example.com',
      timeout: 'PT30S',
      archive: false,
      'auth.tokenUrl': 'https://login.example.com/token',
      'auth.clientId': 'console',
    } as never,
    secretsSet: ['auth.clientSecret'],
    certificate: null,
    facts: [{ label: 'Notes', value: '1,204' }],
    checkMillis: 41.6,
    healthChangedAt: '2026-12-25T11:00:00Z',
    createdAt: '2026-12-20T10:00:00Z',
    ...over,
  };
}
