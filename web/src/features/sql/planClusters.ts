import type { SearchClusterRef, SearchPlan } from './api.ts';

/** Every cluster the plan names, by id: the ones searched, the ones refused for permission and the planned ones. */
export function clusterRefs(plan: SearchPlan | null): Map<string, SearchClusterRef> {
  const refs = new Map<string, SearchClusterRef>();
  if (!plan) return refs;
  for (const c of [...plan.scope.searched, ...plan.scope.notReadable, ...plan.clusters.map((p) => p.cluster)]) {
    refs.set(c.id, c);
  }
  return refs;
}

/** The names of the clusters the plan names, by id; a cluster the plan does not know is shown by its id. */
export function clusterNames(plan: SearchPlan | null): Map<string, string> {
  return new Map([...clusterRefs(plan)].map(([id, c]) => [id, c.name]));
}

/** The plan's estimated message count per cluster; null is unknown, never zero. */
export function clusterEstimates(plan: SearchPlan | null): Map<string, number | null> {
  return new Map((plan?.clusters ?? []).map((c) => [c.cluster.id, c.estimate.messages]));
}
