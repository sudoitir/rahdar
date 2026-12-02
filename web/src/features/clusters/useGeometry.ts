import { useState } from 'react';

import type { TopologyGraph } from './api.ts';
import { placeGeometry, shapeOf, type Geometry } from './layout.ts';

/**
 * Where the boxes are, laid out again only when the graph's shape changes (its signature or its node ids). A read
 * that changes a figure or a word returns the same geometry object, so nothing that depends on it runs again.
 */
export function useGeometry(graph: TopologyGraph): Geometry {
  const shape = shapeOf(graph);
  const [held, setHeld] = useState(() => ({ shape, geometry: placeGeometry(graph) }));
  if (held.shape === shape) return held.geometry;
  const next = { shape, geometry: placeGeometry(graph) };
  setHeld(next);
  return next.geometry;
}
