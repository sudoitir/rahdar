import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen } from '@testing-library/react';

import { renderThemed, SCHEMES, settle } from '../../test/browser.tsx';
import { ProduceRecord } from './ProduceRecord.tsx';

beforeAll(() => onlineManager.setOnline(false));
afterAll(async () => {
  onlineManager.setOnline(true);
  await browserPage.viewport(1920, 1080);
});

describe.each(SCHEMES)('the buttons of a long produce form in %s', (scheme) => {
  it.each([600, 900])("stand clear of the dialog's edge while it scrolls, in a window %i px tall", async (height) => {
    await browserPage.viewport(1280, height);
    renderThemed(
      <QueryClientProvider client={new QueryClient()}>
        <ProduceRecord
          clusterId="k1"
          subscriptionName="orders"
          topicId="kafka.topic/orders"
          opened
          onClose={() => undefined}
        />
      </QueryClientProvider>,
      scheme,
    );
    const dialog = await screen.findByRole('dialog', { name: 'Produce to orders' });
    const cancel = await screen.findByRole('button', { name: 'Cancel' });
    const scroller = [dialog, ...dialog.querySelectorAll<HTMLElement>('*')].find(
      (el) => el.scrollHeight > el.clientHeight + 1 && ['auto', 'scroll'].includes(getComputedStyle(el).overflowY),
    );
    const gap = () => dialog.getBoundingClientRect().bottom - cancel.getBoundingClientRect().bottom;
    await settle(() => `${gap()}:${getComputedStyle(dialog).opacity}`);
    const card = Number.parseFloat(getComputedStyle(document.documentElement).fontSize) * 1.25;
    for (const at of [0, 40, scroller?.scrollHeight ?? 0]) {
      scroller?.scrollTo(0, at);
      await settle(() => String(gap()));
      expect(gap()).toBeGreaterThanOrEqual(card - 1);
      expect(gap()).toBeLessThanOrEqual(card * 2);
    }
  });
});
