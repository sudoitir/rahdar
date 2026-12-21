import { describe, expect, it } from 'vitest';

import { FEATURES } from './features.ts';
import { matchView, sameViewOn } from '../kernel/nav/currentView.ts';
import { matchEstate } from '../kernel/nav/estateNav.ts';

describe('matchView (ADR-0109)', () => {
  it('does not take the registration page for a cluster called new', () => {
    expect(matchView('/clusters/new', FEATURES)).toBeNull();
    expect(matchView('/clusters/newer/topology', FEATURES)?.clusterId).toBe('newer');
  });

  it('names the view an address is under, by the longest navigation path', () => {
    const view = matchView('/clusters/c1/subscriptions/orders/messages', FEATURES);
    expect(view?.clusterId).toBe('c1');
    expect(view?.item?.label).toBe('Subscriptions');
    expect(view?.groupLabel).toBe('Messaging');
  });

  it('distinguishes a view from another that starts with the same letters', () => {
    expect(matchView('/clusters/c1/artemis/config-diff', FEATURES)?.item?.label).toBe('Config diff');
    expect(matchView('/clusters/c1/artemis/configuration', FEATURES)?.item?.label).toBe('Configuration');
  });

  it('is nothing outside a cluster, and no view on a cluster address no view claims', () => {
    expect(matchView('/admin', FEATURES)).toBeNull();
    expect(matchView('/clusters/c1/no-such-view', FEATURES)?.item).toBeUndefined();
  });

  it('names the Overview at the cluster address, with or without a trailing slash, and nowhere else', () => {
    expect(matchView('/clusters/c1', FEATURES)?.item?.label).toBe('Overview');
    expect(matchView('/clusters/c1/', FEATURES)?.item?.label).toBe('Overview');
    expect(matchView('/clusters/c1', FEATURES)?.groupLabel).toBe('Observe');
    expect(matchView('/clusters/c1/topology', FEATURES)?.item?.label).toBe('Topology');
  });
});

describe('sameViewOn', () => {
  it('opens the same view on another cluster, without its search', () => {
    expect(sameViewOn('c2', matchView('/clusters/c1/subscriptions', FEATURES))).toBe('/clusters/c2/subscriptions');
  });

  it('keeps a view only on a cluster whose ledger can do its feature', () => {
    const view = matchView('/clusters/c1/artemis/configuration', FEATURES);
    expect(sameViewOn('c2', view, { 'artemis.configuration': 'AVAILABLE' })).toBe('/clusters/c2/artemis/configuration');
    expect(sameViewOn('c2', view, { 'artemis.configuration': 'NOT_APPLICABLE' })).toBe('/clusters/c2');
    // A cluster that has not said anything about it is not told it cannot.
    expect(sameViewOn('c2', view, {})).toBe('/clusters/c2/artemis/configuration');
  });

  it('keeps the Overview as the cluster address, with no trailing slash', () => {
    expect(sameViewOn('c2', matchView('/clusters/c1', FEATURES))).toBe('/clusters/c2');
  });

  it("opens the cluster's landing page when there is no view to keep", () => {
    expect(sameViewOn('c2', null)).toBe('/clusters/c2');
  });
});

describe('the estate entry an address is under (ADR-0235)', () => {
  it('is the Dashboard only at the root, and the longest matching entry elsewhere', () => {
    expect(matchEstate('/', FEATURES)?.item?.label).toBe('Dashboard');
    expect(matchEstate('/operations/0193', FEATURES)?.item?.label).toBe('Operations');
    expect(matchEstate('/clusters/new', FEATURES)?.item?.label).toBe('Clusters');
    expect(matchEstate('/clusters', FEATURES)).toMatchObject({ groupLabel: 'Overview' });
    expect(matchEstate('/settings', FEATURES)).toMatchObject({ groupLabel: 'Administration' });
    expect(matchEstate('/account', FEATURES)?.item).toBeUndefined();
  });

  it('is none inside a cluster', () => {
    expect(matchEstate('/clusters/c1/settings', FEATURES)).toBeNull();
  });
});
