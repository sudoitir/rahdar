import { describe, expect, it, vi } from 'vitest';

import { clusterKey } from '../../kernel/api/request.ts';
import { clustersFeature } from './feature.ts';

describe('the features signal', () => {
  it('reads the lists again that may be short, and nothing that is being confirmed', () => {
    const invalidate = vi.fn();
    clustersFeature.streamTopics!.features({ clusterId: 'c1', data: '', invalidate });
    const asked = invalidate.mock.calls.map(([key]) => key as readonly unknown[]);
    expect(asked).toContainEqual(clusterKey('c1', 'subscriptions'));
    expect(asked).toContainEqual(clusterKey('c1', 'kafka', 'groups'));
    for (const list of ['bindings', 'policies', 'shovels', 'federation', 'vhosts']) {
      expect(asked).toContainEqual(clusterKey('c1', 'rabbitmq', list));
    }
    expect(asked).toContainEqual(clusterKey('c1', 'consumer-health'));
    expect(asked).toContainEqual(clusterKey('c1', 'dead-letters'));
    // An offset reset's plan is read under its group: numbers must not change under a hold.
    const plan = clusterKey('c1', 'kafka', 'group', 'billing', 'plan');
    expect(asked.some((key) => key.every((part, i) => plan[i] === part))).toBe(false);
  });
});
