import { Button, Text } from '@mantine/core';
import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { axeViolations, contentWidth, Frame, renderThemed, SCHEMES, settle } from '../../test/browser.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { ConnectionCheck, EnvironmentView } from './api.ts';
import classes from './Clusters.module.css';
import { environmentColumns } from './environmentColumns.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { ConnectionCheckPanel } from './ConnectionCheckPanel.tsx';

/** The environments table as Chromium lays it out with a name as long as an administrator can type, and the notices. */

const LONG = 'customer-order-fulfilment-backlog-on-the-eu-west-primary-broker-pair-'.repeat(2);

const environments: EnvironmentView[] = [
  { id: 'e1', name: LONG, colour: '#e03131', sortOrder: 0 },
  { id: 'e2', name: 'staging', colour: null, sortOrder: 1 },
];

const table = (
  <DataTable
    variant="static"
    label="Environments"
    columns={environmentColumns(
      () => {},
      () => {},
    )}
    data={environments}
    rowKey={(e) => e.id}
    empty={null}
  />
);

describe.each([contentWidth(1280), 640])('the environments table in a %i px box', (width) => {
  it('keeps a long name inside its box', async () => {
    renderThemed(<Frame width={width}>{table}</Frame>, 'light');
    const element = await screen.findByRole('table');
    await settle(() => [...element.querySelectorAll('th')].map((th) => th.getBoundingClientRect().width).join(','));
    const frame = element.parentElement!;
    expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth);
  });
});

const probed: ConnectionCheck = {
  system: 'artemis',
  version: { text: '2.44.0', exact: true },
  supported: true,
  nodes: [
    {
      id: `${LONG}:61616`,
      address: `http://${LONG}:8161/console/jolokia`,
      functions: [],
      outcome: 'OK',
      version: { text: '2.44.0', support: 'SUPPORTED' },
      artemis: {
        nativeNodeId: 'f7734597-a768-11f1-aa4c-ceae3fa2df1d',
        haRole: 'PRIMARY',
        urlSource: 'DERIVED',
        management: 'ACCEPTED',
        core: 'REJECTED',
      },
    },
    {
      id: 'artemis-backup:61616',
      address: null,
      functions: [],
      outcome: 'OK',
      version: { text: '2.44.0', support: 'SUPPORTED' },
      artemis: {
        nativeNodeId: 'f7734597-a768-11f1-aa4c-ceae3fa2df1d',
        haRole: 'BACKUP',
        urlProblem: 'OTHER_BROKER',
        management: 'ACCEPTED',
        core: 'NOT_TRIED',
      },
    },
  ],
  access: [
    {
      applicable: true,
      capability: 'notifications',
      status: 'UNAVAILABLE',
      reason: 'The broker has no notification address.',
    },
  ],
  contributions: {},
  features: [],
};

describe.each([contentWidth(1280), 640])('the connection check table in a %i px box', (width) => {
  it('keeps long names and addresses inside its box', async () => {
    renderThemed(
      <Frame width={width}>
        <ConnectionCheckPanel check={probed} />
      </Frame>,
      'light',
    );
    const element = await screen.findByRole('table', { name: 'Nodes found by the check' });
    await settle(() => [...element.querySelectorAll('th')].map((th) => th.getBoundingClientRect().width).join(','));
    const frame = element.parentElement!;
    expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth);
  });
});

describe('the bar of a connection form', () => {
  // The column a section has at 200% zoom, and the one a form of one column takes.
  it.each([328, 640])('holds its reason and its buttons inside itself at %i px', (width) => {
    renderThemed(
      <Frame width={width}>
        <div className={`${classes.actions} ${classes.stickyActions}`} data-testid="bar">
          <Text size="xs" className={classes.reason}>
            Check again: the values changed since the last check.
          </Text>
          <Button variant="default">Check connection</Button>
          <Button>Save connection</Button>
        </div>
      </Frame>,
      'light',
    );
    const rect = (element: Element) => element.getBoundingClientRect();
    const bar = rect(screen.getByTestId('bar'));
    const reason = rect(screen.getByText(/^Check again/));
    const buttons = screen.getAllByRole('button').map(rect);
    for (const part of [reason, ...buttons]) {
      expect(part.left).toBeGreaterThanOrEqual(bar.left + 20);
      expect(part.right).toBeLessThanOrEqual(bar.right - 20);
    }
    expect(buttons[0].top).toBeCloseTo(buttons[1].top, 0);
    // Beside the buttons where there is room, and over them where not.
    if (width < 480) expect(reason.bottom).toBeLessThanOrEqual(buttons[0].top);
    else expect(reason.right).toBeLessThanOrEqual(buttons[0].left);
  });
});

describe.each(SCHEMES)('cluster parts in the %s scheme', (scheme) => {
  it('has no accessibility violations in the environments table', async () => {
    const { container } = renderThemed(<Frame width={contentWidth(1280)}>{table}</Frame>, scheme);
    await screen.findByRole('table');
    expect(await axeViolations(container)).toEqual([]);
  });

  it('has no accessibility violations in the connection check table', async () => {
    const { container } = renderThemed(
      <Frame width={contentWidth(1280)}>
        <ConnectionCheckPanel check={probed} />
      </Frame>,
      scheme,
    );
    await screen.findByRole('table', { name: 'Nodes found by the check' });
    expect(await axeViolations(container)).toEqual([]);
  });

  it('has no accessibility violations in a notice of each tone', async () => {
    const { container } = renderThemed(
      <Frame width={contentWidth(1280)}>
        <Notice title="Needs attention" tone="warning">
          Node broker-2 is not reachable.
        </Notice>
        <Notice title="Two nodes are live in one pair" tone="danger">
          Both nodes are serving.
        </Notice>
        <Notice title="Discovered topology" tone="info">
          This is what will be saved.
        </Notice>
      </Frame>,
      scheme,
    );
    await screen.findByText('Needs attention');
    expect(await axeViolations(container)).toEqual([]);
  });
});
