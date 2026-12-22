import { http, HttpResponse } from 'msw';

import { paged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { CLUSTER } from '../../test/overview.ts';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import type { ClusterOverviewView } from './api.ts';

export { CLUSTER, figure, overviewOf } from '../../test/overview.ts';

/** What the shell reads on any cluster screen, with the overview answered by `body`. */
export function shellWith(body: () => Response | ClusterOverviewView, system = ARTEMIS_SYSTEM) {
  server.use(
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(paged([{ id: CLUSTER, name: 'prod', health: 'OK', nodeCount: 2 }])),
    ),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ops',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get(`*/api/v1/clusters/${CLUSTER}`, () =>
      HttpResponse.json({
        id: CLUSTER,
        name: 'prod',
        description: null,
        system,
        kinds: ARTEMIS_KINDS,
        topology: { clusterId: CLUSTER, nodes: [], unmanaged: [] },
        health: { clusterId: CLUSTER, level: 'OK', splitBrain: 'NONE', replicationBehind: false, notes: [] },
        features: ledger(),
      }),
    ),
    http.get(`*/api/v1/clusters/${CLUSTER}/overview`, () => {
      const result = body();
      return result instanceof Response ? result : HttpResponse.json(result);
    }),
  );
}
