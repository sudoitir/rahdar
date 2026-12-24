import type { DependencyView } from './api.ts';

/** An application that writes to a topic one group reads, copied to a second cluster. */
export const VIEW: DependencyView = {
  things: [
    { id: 0, type: 'APPLICATION', name: 'shop', namedBy: 'CLIENT_ID', clusterId: null, start: true },
    { id: 1, type: 'DESTINATION', name: 'orders', clusterId: 'c1', start: false },
    { id: 2, type: 'SUBSCRIPTION', name: 'billing/orders', clusterId: 'c1', start: false },
    { id: 3, type: 'DESTINATION', name: 'orders', clusterId: 'c2', start: false },
    { id: 4, type: 'APPLICATION', name: 'billing', namedBy: 'CLIENT_ID', clusterId: null, start: false },
  ],
  links: [
    { from: 0, to: 1, via: null },
    { from: 1, to: 2, via: null },
    { from: 1, to: 3, via: 'SHOVEL' },
    { from: 2, to: 4, via: null },
  ],
  clusters: [
    { id: 'c1', name: 'eu', writersUnknown: false, incomplete: false },
    { id: 'c2', name: 'us', writersUnknown: false, incomplete: false },
  ],
  cut: false,
  partial: false,
};
