/**
 * The address of a cluster's view. A view whose path is empty is the cluster's own address, its Overview, so there is
 * no trailing slash to make a second address for the same page.
 */
export function clusterViewPath(clusterId: string, path: string): string {
  return path === '' ? `/clusters/${clusterId}` : `/clusters/${clusterId}/${path}`;
}
