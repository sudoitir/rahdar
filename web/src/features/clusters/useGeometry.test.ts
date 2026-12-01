import { renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { KAFKA_RACKS, RABBIT_ALARM } from '../../test/topologyGraphs.ts';
import { useGeometry } from './useGeometry.ts';

describe('useGeometry', () => {
  it('lays out again only when the shape changes: a re-read of an equal graph keeps the same geometry', () => {
    const { result, rerender } = renderHook(({ graph }) => useGeometry(graph), {
      initialProps: { graph: KAFKA_RACKS },
    });
    const first = result.current;

    // A new object with other figures and words, as a refetch returns, but the same signature and node ids.
    rerender({
      graph: { ...KAFKA_RACKS, observedAt: 'later', nodes: KAFKA_RACKS.nodes.map((n) => ({ ...n, state: 'Busy' })) },
    });
    expect(result.current).toBe(first);
    expect(result.current.bounds).toBe(first.bounds);

    rerender({ graph: RABBIT_ALARM });
    expect(result.current).not.toBe(first);
  });
});
