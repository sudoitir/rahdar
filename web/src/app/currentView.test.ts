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
  const on = (path: string) => matchView(path, FEATURES);

  it('keeps the view, its filter, sort and time, and drops what names something of the cluster left behind', () => {
    const search = { q: 'orders', sort: '-depth', subscription: 'artemis.queue/orders', page: 3 };
    expect(sameViewOn('c2', on('/clusters/c1/subscriptions'), search)).toEqual({
      to: '/clusters/c2/subscriptions',
      search: { q: 'orders', sort: '-depth' },
    });
    expect(sameViewOn('c2', on('/clusters/c1/metrics'), { range: '24h', subject: 'orders' }).search).toEqual({
      range: '24h',
    });
  });

  it('drops the search of a page below the view: it is not the view that reads it', () => {
    expect(sameViewOn('c2', on('/clusters/c1/subscriptions/orders/messages'), { q: 'x', sort: 'y' })).toEqual({
      to: '/clusters/c2/subscriptions',
      search: {},
    });
  });

  it("goes to the cluster's landing page when it cannot do the view's feature", () => {
    const view = on('/clusters/c1/artemis/configuration');
    const kept = { to: '/clusters/c2/artemis/configuration', search: { tab: 'diverts' } };
    const landing = { to: '/clusters/c2', search: {} };
    const search = { tab: 'diverts', item: 'x' };
    expect(sameViewOn('c2', view, search, { 'artemis.configuration': 'AVAILABLE' })).toEqual(kept);
    expect(sameViewOn('c2', view, search, { 'artemis.configuration': 'NOT_APPLICABLE' })).toEqual(landing);
    // Not known yet is not "cannot".
    expect(sameViewOn('c2', view, search, {})).toEqual(kept);
  });

  it('goes to the landing page from the Overview and from outside any cluster', () => {
    expect(sameViewOn('c2', on('/clusters/c1'), {})).toEqual({ to: '/clusters/c2', search: {} });
    expect(sameViewOn('c2', null, { q: 'orders' })).toEqual({ to: '/clusters/c2', search: {} });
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
