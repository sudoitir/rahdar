import type { ReactNode } from 'react';
import { AppShell, Button, NativeSelect, SegmentedControl, TextInput } from '@mantine/core';
import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderThemed, settle } from '../../test/browser.tsx';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable, type Column, type TableToolbar } from '../../ui/table/index.ts';
import { Toolbar } from '../../ui/Toolbar.tsx';
import shell from './RootLayout.module.css';

/**
 * The one rhythm of space (docs/design-system.md, "The rhythm of a page"), measured on the shell's own main area: what
 * a reader sees as crooked is a few pixels, which no reading of a stylesheet finds.
 */

const REM = 16;
const HEADER = 48;

interface Row {
  id: number;
  name: string;
}

const ROWS: Row[] = [
  { id: 0, name: 'ORDERS.inbound' },
  { id: 1, name: 'SHIPPING.priority' },
];

const NAME: Column<Row> = {
  id: 'name',
  header: 'Name',
  accessor: (r) => r.name,
  kind: 'text',
  priority: 'essential',
};
const ID: Column<Row> = { id: 'id', header: 'Partition', accessor: (r) => r.id, kind: 'number', priority: 'essential' };
const BY_NAME = [NAME, ID];
const BY_NUMBER = [ID, NAME];

function table(
  options: { variant?: 'grid' | 'static'; columns?: Column<Row>[]; data?: Row[]; toolbar?: TableToolbar } = {},
) {
  const { variant = 'grid', columns = BY_NAME, data = ROWS, toolbar } = options;
  return (
    <DataTable
      variant={variant}
      label="Queues"
      columns={columns}
      data={data}
      rowKey={(r) => String(r.id)}
      empty={<EmptyState kind="empty" title="No queues" description="A queue appears here once a client creates it." />}
      height={{ maxRows: 10 }}
      toolbar={toolbar}
    />
  );
}

const filter = <TextInput label="Filter queues" />;
const pager = <Pager page={1} pageSize={10} total={2} onChange={() => {}} label="queues" />;

async function show(children: ReactNode) {
  const view = renderThemed(
    <AppShell header={{ height: HEADER }} padding={0}>
      <AppShell.Header />
      <AppShell.Main className={shell.main}>
        {/* The main area's own child is the page's gutter, as a cluster's layout is. */}
        <div>
          <Page>{children}</Page>
        </div>
      </AppShell.Main>
    </AppShell>,
    'light',
  );
  await settle(() => view.container.querySelector('main')!.innerHTML.length + ':' + box(title()).top);
  return view;
}

const box = (element: Element) => element.getBoundingClientRect();
const title = () => screen.getByRole('heading', { level: 1 });
const button = (name: string | RegExp) => screen.getByRole('button', { name });

/** The box of what is written in `element`, not of the element. */
function text(element: Element): DOMRect {
  const range = document.createRange();
  range.selectNodeContents(element);
  return range.getBoundingClientRect();
}

describe('the title', () => {
  const content = <div>The first content.</div>;
  const long = 'one-node.example.org:61616 is unreachable; '.repeat(8);

  it.each<[string, ReactNode]>([
    ['alone', <PageHeader key="h" title="Queues" />],
    ['with an action', <PageHeader key="h" title="Queues" actions={<Button>Create queue</Button>} />],
    ['with a status of two lines', <PageHeader key="h" title="Queues" meta={<span>{long}</span>} />],
    [
      'with a status of two lines and an action',
      <PageHeader key="h" title="Queues" meta={<span>{long}</span>} actions={<Button>Create queue</Button>} />,
    ],
    ['with a description', <PageHeader key="h" title="Queues" description="Every queue on the cluster." />],
  ])('stands on one height, clear of the header, %s', async (_, header) => {
    await show([header, content]);
    const line = box(title());
    // One rem of air, then a line as tall as a control with the title in its middle.
    expect(line.top + line.height / 2).toBeCloseTo(HEADER + REM + (1.875 * REM) / 2, 0);
  });

  it('gives an action on its line the same air above and below', async () => {
    await show([<PageHeader key="h" title="Queues" actions={<Button>Create queue</Button>} />, content]);
    const action = box(button('Create queue'));
    expect(action.top - HEADER).toBeCloseTo(REM, 0);
    expect(box(screen.getByText('The first content.')).top - action.bottom).toBeCloseTo(REM, 0);
  });
});

describe('the edges of a table', () => {
  const place = {
    page: (body: ReactNode, name: string) => [<PageHeader key="h" title={name} />, <div key="t">{body}</div>],
    section: (body: ReactNode, name: string) => [
      <PageHeader key="h" title="Page" />,
      <Section key="s" title={name}>
        {body}
      </Section>,
    ],
    card: (body: ReactNode, name: string) => [
      <PageHeader key="h" title="Page" />,
      <Section key="s" title={name} variant="card">
        {body}
      </Section>,
    ],
  };

  describe.each(['page', 'section', 'card'] as const)('on a %s', (where) => {
    it.each(['grid', 'static'] as const)('start on the edge of the heading and the filter (%s)', async (variant) => {
      await show(place[where](table({ variant, toolbar: { start: filter, end: pager } }), 'Heading'));
      const edge = box(screen.getByRole('heading', { name: 'Heading' })).left;
      expect(box(screen.getByRole('textbox', { name: 'Filter queues' })).left).toBeCloseTo(edge, 0);
      expect(text(screen.getByRole('columnheader', { name: 'Name' })).left).toBeCloseTo(edge, 0);
      expect(text(screen.getByRole('rowheader', { name: /ORDERS/ })).left).toBeCloseTo(edge, 0);
    });

    it.each(['grid', 'static'] as const)('start there when the first column is a number (%s)', async (variant) => {
      await show(place[where](table({ variant, columns: BY_NUMBER }), 'Heading'));
      const edge = box(screen.getByRole('heading', { name: 'Heading' })).left;
      expect(text(screen.getByRole('columnheader', { name: 'Partition' })).left).toBeCloseTo(edge, 0);
      expect(text(screen.getByRole('rowheader', { name: '0' })).left).toBeCloseTo(edge, 0);
    });

    it('starts what it says of no rows there too', async () => {
      await show(place[where](table({ data: [] }), 'Heading'));
      const edge = box(screen.getByRole('heading', { name: 'Heading' })).left;
      expect(text(screen.getByText('No queues')).left).toBeCloseTo(edge, 0);
    });
  });
});

describe('the row of controls', () => {
  const middle = (element: Element) => box(element).top + box(element).height / 2;
  const columns = () => button(/^Columns/);

  it('is one, with the filters at the start and the count, Columns and the action at the end', async () => {
    await show([
      <PageHeader key="h" title="Queues" />,
      <div key="t">{table({ toolbar: { start: filter, end: pager, primary: <Button>New queue</Button> } })}</div>,
    ]);
    const field = middle(screen.getByRole('textbox', { name: 'Filter queues' }));
    expect(middle(columns())).toBeCloseTo(field, 0);
    expect(middle(button('New queue'))).toBeCloseTo(field, 0);
    // A line of text is as tall as its letters need, so its middle falls between two pixels.
    expect(Math.abs(middle(screen.getByText(/of 2 queues/)) - field)).toBeLessThan(1);
    expect(box(columns()).left - text(screen.getByText(/of 2 queues/)).right).toBeCloseTo(REM / 2, 0);
    expect(box(button('New queue')).left - box(columns()).right).toBeCloseTo(REM / 2, 0);
    expect(Math.abs(box(screen.getByRole('grid')).top - box(columns()).bottom - 0.75 * REM)).toBeLessThan(1);
  });

  it.each<[string, ReactNode[], string]>([
    [
      'a toolbar',
      [
        <PageHeader key="h" title="Queues" />,
        <Toolbar key="b" label="Queue filters" start={filter} primary={<Button>New queue</Button>} />,
        <div key="t">{table({ toolbar: { end: pager } })}</div>,
      ],
      'group',
    ],
    [
      "a section's heading",
      [
        <PageHeader key="h" title="Page" />,
        <Section key="s" title="Queues" actions={<Button>New queue</Button>}>
          {table({ variant: 'static' })}
        </Section>,
      ],
      'heading',
    ],
    [
      'the title',
      [<PageHeader key="h" title="Queues" actions={<Button>New queue</Button>} />, <div key="t">{table()}</div>],
      'title',
    ],
  ])('takes the Columns control into %s right above the table', async (_, page) => {
    await show(page);
    expect(middle(columns())).toBeCloseTo(middle(button('New queue')), 0);
    expect(box(button('New queue')).left - box(columns()).right).toBeCloseTo(REM / 2, 0);
    // The keyboard meets it where the eye does: before the action beside it and before the table.
    const FOLLOWING = Node.DOCUMENT_POSITION_FOLLOWING;
    const rows = screen.queryByRole('grid') ?? screen.getByRole('table');
    expect(columns().compareDocumentPosition(button('New queue')) & FOLLOWING).toBe(FOLLOWING);
    expect(columns().compareDocumentPosition(rows) & FOLLOWING).toBe(FOLLOWING);
    expect(within(screen.getByRole('group', { name: 'Queues controls' })).getByText('Columns')).toBeVisible();
  });

  it('keeps the Columns control with its table when something stands between it and the row', async () => {
    await show([
      <PageHeader key="h" title="Queues" />,
      <p key="p">What the table does not say.</p>,
      <div key="t">{table()}</div>,
    ]);
    expect(box(columns()).top).toBeGreaterThan(box(screen.getByText('What the table does not say.')).bottom);
  });

  it('holds every control at one height', async () => {
    await show([
      <PageHeader key="h" title="Queues" actions={<Button>Create queue</Button>} />,
      <Toolbar
        key="b"
        label="Queue filters"
        start={
          <>
            <TextInput size="xs" aria-label="Small" />
            <TextInput aria-label="Default" />
            <NativeSelect size="md" aria-label="Choice" data={['Any']} />
            <Button size="xs">Extra small</Button>
            <Button size="compact-sm">Compact</Button>
          </>
        }
        end={<SegmentedControl size="xs" data={['Open', 'All']} data-testid="segments" />}
      />,
    ]);
    const controls = [
      ...screen.getAllByRole('button'),
      ...screen.getAllByRole('textbox'),
      screen.getByRole('combobox'),
      screen.getByTestId('segments'),
    ];
    expect(controls).toHaveLength(7);
    for (const control of controls) expect(box(control).height).toBeCloseTo(1.875 * REM, 0);
  });
});

describe('groups', () => {
  it('stand two rems apart, each heading closer to what it heads', async () => {
    await show([
      <PageHeader key="h" title="Queue" />,
      <Section key="a" title="Properties">
        <DescriptionList label="Properties" items={[{ term: 'Name', value: 'ORDERS' }]} />
      </Section>,
      <Section key="b" title="Consumers">
        <p style={{ margin: 0 }}>None is connected.</p>
      </Section>,
    ]);
    const [first, second] = ['Properties', 'Consumers'].map((name) => box(screen.getByRole('region', { name })));
    expect(second!.top - first!.bottom).toBeCloseTo(2 * REM, 0);
    const heading = box(screen.getByRole('heading', { name: 'Consumers' }));
    expect(box(screen.getByText('None is connected.')).top - heading.bottom).toBeCloseTo(0.75 * REM, 0);
  });
});
