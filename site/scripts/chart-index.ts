/**
 * The Helm repository at `/charts`: an index whose entries point at the chart files of the GitHub releases, so
 * `helm repo add` and GitOps tools need no registry. Helm reads YAML, and JSON is YAML.
 */
export interface ChartRelease {
  tag_name: string;
  published_at: string | null;
  assets?: { name: string; browser_download_url: string; digest?: string | null }[];
}

/** Helm wants SemVer, which has no leading zeros: release 2027.01.3 is chart 2027.1.3. */
export const chartVersion = (tag: string): string => tag.split('.').map(Number).join('.');

/** Newest first, as they are given. A chart without a digest is left out: Helm could not check what it downloads. */
export function chartIndex(releases: ChartRelease[], name: string, description: string, home: string) {
  const entries = releases.flatMap((r) => {
    const asset = r.assets?.find((a) => a.name === `rahdar-chart-${r.tag_name}.tgz`);
    const digest = /^sha256:([0-9a-f]{64})$/.exec(asset?.digest ?? '')?.[1];
    if (!asset || !digest) return [];
    return [
      {
        apiVersion: 'v2',
        name,
        description,
        home,
        icon: `${home}/favicon.svg`,
        type: 'application',
        version: chartVersion(r.tag_name),
        appVersion: r.tag_name,
        created: r.published_at ?? '1970-01-01T00:00:00Z',
        digest,
        urls: [asset.browser_download_url],
      },
    ];
  });
  return { apiVersion: 'v1', entries: entries.length ? { [name]: entries } : {} };
}
