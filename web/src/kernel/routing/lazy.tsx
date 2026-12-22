import { lazy, Suspense, type ComponentType, type ReactNode } from 'react';
import { lazyRouteComponent } from '@tanstack/react-router';

import { LoadingState } from '../../ui/LoadingState.tsx';
import type { ModuleId } from '../feature.ts';
import { FeatureGate } from '../shell/FeatureGate.tsx';
import { FeatureRoute } from '../shell/FeatureRoute.tsx';

/** The named export `exportName` of the module `load` imports, as the default export `lazyRouteComponent` expects. */
function namedExport<K extends string, P extends object>(
  load: () => Promise<{ [Name in NoInfer<K>]: (props: P) => ReactNode }>,
  exportName: K,
) {
  return lazyRouteComponent((): Promise<{ default: (props: P) => ReactNode }> =>
    load().then((module) => ({ default: module[exportName] })),
  );
}

/** A view behind the cluster feature it needs, or none. */
function gated(feature: string | undefined, view: ReactNode): ReactNode {
  return feature === undefined ? view : <FeatureRoute feature={feature}>{view}</FeatureRoute>;
}

/**
 * A feature's view, loaded when its route is first opened or preloaded on intent, so its code and
 * everything only it uses is a chunk of its own. A feature's `feature.ts` registers its routes at
 * startup, which makes its views the one thing it must not import statically. Behind the same
 * {@link FeatureGate} as any view: a disabled feature shows the page explaining it. A view that needs a cluster
 * feature (`clusterFeature`, ADR-0258) shows the page saying the cluster cannot do it, with why, on a cluster that cannot.
 */
export function lazyFeatureView<K extends string>(
  feature: ModuleId,
  load: () => Promise<{ [Name in NoInfer<K>]: () => ReactNode }>,
  exportName: K,
  clusterFeature?: string,
) {
  const View = namedExport(load, exportName);
  const FeatureView = () => <FeatureGate feature={feature}>{gated(clusterFeature, <View />)}</FeatureGate>;
  FeatureView.preload = () => View.preload?.();
  return FeatureView;
}

/**
 * A slot contribution whose code, and what it pulls in, loads when the slot first renders it. The
 * contribution carries its own loading state, so the screen that hosts the slot never waits for it;
 * until its code arrives a frame of `blockSize` (a CSS length) holds its place, or `fallback` when the contribution
 * knows the shape of what it will draw and can reserve it exactly.
 */
export function lazySlot<K extends string, P extends object>(
  load: () => Promise<{ [Name in NoInfer<K>]: (props: P) => ReactNode }>,
  exportName: K,
  blockSize = '12rem',
  fallback?: ReactNode,
): ComponentType<P> & { preload: () => void } {
  // React's own lazy, not the router's: a slot has its own boundary, and the router's calls `use()` in one render and not
  // in the next when the code arrives between them, which React reports as an error.
  const Contribution = lazy(() => load().then((module) => ({ default: module[exportName] as ComponentType<P> })));
  const LazySlot = (props: P) => (
    <Suspense fallback={fallback ?? <LoadingState label="Loading" blockSize={blockSize} />}>
      <Contribution {...props} />
    </Suspense>
  );
  // A section list calls it when the pointer reaches a link, so the code is there when it is opened.
  LazySlot.preload = () => void load();
  return LazySlot;
}
