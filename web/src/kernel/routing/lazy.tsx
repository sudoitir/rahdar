import { Suspense, type ComponentType, type ReactNode } from 'react';
import { lazyRouteComponent } from '@tanstack/react-router';

import { LoadingState } from '../../ui/LoadingState.tsx';
import type { ModuleId } from '../feature.ts';
import { FeatureGate } from '../shell/FeatureGate.tsx';
import { SystemGate } from '../shell/SystemGate.tsx';
import { ViewGate } from '../shell/ViewGate.tsx';

/** The named export `exportName` of the module `load` imports, as the default export `lazyRouteComponent` expects. */
function namedExport<K extends string, P extends object>(
  load: () => Promise<{ [Name in NoInfer<K>]: (props: P) => ReactNode }>,
  exportName: K,
) {
  return lazyRouteComponent((): Promise<{ default: (props: P) => ReactNode }> =>
    load().then((module) => ({ default: module[exportName] })),
  );
}

/** A view behind the gate that applies to it: a system's, a declared view's, or none. */
function gated(gate: string | { view: string } | undefined, view: ReactNode): ReactNode {
  if (gate === undefined) return view;
  if (typeof gate === 'string') return <SystemGate system={gate}>{view}</SystemGate>;
  return <ViewGate view={gate.view}>{view}</ViewGate>;
}

/**
 * A feature's view, loaded when its route is first opened or preloaded on intent, so its code and
 * everything only it uses is a chunk of its own. A feature's `feature.ts` registers its routes at
 * startup, which makes its views the one thing it must not import statically. Behind the same
 * {@link FeatureGate} as any view: a disabled feature shows the page explaining it. A view that exists
 * for one broker system (`system`) shows the not-found page on a cluster that runs another, and one that belongs to
 * every system declaring it (`{ view }`, ADR-0244) shows it on a cluster whose `views` lack it.
 */
export function lazyFeatureView<K extends string>(
  feature: ModuleId,
  load: () => Promise<{ [Name in NoInfer<K>]: () => ReactNode }>,
  exportName: K,
  gate?: string | { view: string },
) {
  const View = namedExport(load, exportName);
  const FeatureView = () => <FeatureGate feature={feature}>{gated(gate, <View />)}</FeatureGate>;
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
  const Contribution = namedExport(load, exportName);
  const LazySlot = (props: P) => (
    <Suspense fallback={fallback ?? <LoadingState label="Loading" blockSize={blockSize} />}>
      <Contribution {...props} />
    </Suspense>
  );
  // A section list calls it when the pointer reaches a link, so the code is there when it is opened.
  LazySlot.preload = () => void Contribution.preload?.();
  return LazySlot;
}
