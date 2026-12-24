import { useState } from 'react';
import { Button, Select, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { OwnerChip } from '../../kernel/auth/OwnerChip.tsx';
import { useCan } from '../../kernel/auth/useCan.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { ListGapNotice } from '../../ui/ListGapNotice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { safeHref } from '../../ui/safeHref.ts';
import { Split } from '../../ui/Split.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable, focusList, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import { NoClusters, RegisterCluster, ShortListEmpty, useClusters } from '../clusters/index.ts';
import { useCatalog, type CatalogItem } from './api.ts';
import classes from './Catalog.module.css';
import { DescribeDialog } from './DescribeDialog.tsx';
import type { CatalogSearch } from './search.ts';

const PAGE_SIZE = 50;

const LIST = 'Catalog';

const keyOf = (i: CatalogItem) => `${i.cluster.id}:${i.id}`;

/** What tells it from another of its name: what contains it, or what it reads. */
const whereOf = (i: CatalogItem) => i.namespace ?? (i.destination === i.name ? undefined : i.destination) ?? undefined;

/** One of several of its name, told apart by something the viewer may not read. */
const isBlurred = (i: CatalogItem) =>
  i.type === 'SUBSCRIPTION' && !whereOf(i) && !i.destination && i.id.split('/').length > 2;

const capital = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);

/** Where the resource's own list is, narrowed to its name. */
const listOf = (i: CatalogItem) =>
  `/clusters/${i.cluster.id}/${i.type === 'SUBSCRIPTION' ? 'subscriptions' : 'destinations'}`;

const COLUMNS: Column<CatalogItem>[] = [
  {
    id: 'name',
    header: 'Name',
    accessor: (i) => i.name,
    cell: (i) => (
      <Link
        to="."
        search={(prev: object) => ({ ...prev, open: keyOf(i) }) as never}
        className={`${linkClasses.link} ${linkClasses.quiet}`}
      >
        <MiddleTruncate text={i.name} />
      </Link>
    ),
    kind: 'identifier',
    priority: 'essential',
    sortKey: 'name',
  },
  {
    id: 'kind',
    groupable: true,
    header: 'Kind',
    accessor: (i) => capital(i.kindLabel),
    kind: 'status',
    priority: 'high',
  },
  {
    id: 'where',
    header: 'On',
    accessor: (i) => whereOf(i) ?? (isBlurred(i) ? 'No access' : ''),
    kind: 'identifier',
    priority: 'high',
  },
  {
    id: 'about',
    header: 'What it is for',
    accessor: (i) => i.description.text ?? '',
    kind: 'text',
    priority: 'high',
  },
  {
    id: 'tags',
    header: 'Tags',
    accessor: (i) => i.description.tags.join(', '),
    kind: 'text',
    priority: 'low',
  },
  {
    id: 'owner',
    groupable: true,
    header: 'Owner',
    accessor: (i) => i.owner?.name ?? '',
    cell: (i) => <OwnerChip team={i.owner} />,
    kind: 'status',
    badge: true,
    priority: 'high',
    sortKey: 'owner',
  },
  {
    id: 'cluster',
    groupable: true,
    header: 'Cluster',
    accessor: (i) => i.cluster.name,
    kind: 'identifier',
    priority: 'essential',
    sortKey: 'cluster',
  },
];

function CatalogPane({
  item,
  onDescribe,
  onClose,
}: Readonly<{
  item: CatalogItem;
  onDescribe: () => void;
  onClose: () => void;
}>) {
  useDisplayZone();
  const { can } = useCan();
  const type = item.type === 'SUBSCRIPTION' ? 'subscription' : 'destination';
  const needed = `${type}:update`;
  const verdict: GateVerdict = isBlurred(item)
    ? { kind: 'blocked', reason: 'You may not see what it reads, so it cannot be told from others of its name.' }
    : can(needed, { clusterId: item.cluster.id, type, name: item.name })
      ? { kind: 'allowed', uncertain: false }
      : { kind: 'blocked', reason: `Describing it needs the ${needed} permission on it.` };
  const { text, link, tags, by, at } = item.description;
  const href = safeHref(link);
  const where = whereOf(item);
  return (
    <>
      <DetailHead
        title={item.name}
        meta={[`${capital(item.kindLabel)}${where ? ` on ${where}` : ''}`, item.cluster.name].join(', ')}
        closeLabel={`Close ${item.name}`}
        onClose={onClose}
        actions={
          <>
            <Button size="xs" variant="default" component={Link} to={listOf(item)} search={{ q: item.name } as never}>
              Open on its cluster
            </Button>
            <PermissionGate verdict={verdict} what={`describing ${item.name}`}>
              <Button size="xs" variant="default" disabled={verdict.kind !== 'allowed'} onClick={onDescribe}>
                {at ? 'Edit' : 'Describe'}
              </Button>
            </PermissionGate>
          </>
        }
      />
      <div className={classes.body}>
        <p className={classes.about}>{text ?? <span className={classes.none}>Nobody has described it yet.</span>}</p>
        <DescriptionList
          items={[
            { term: 'Owner', value: <OwnerChip team={item.owner} /> },
            ...(href
              ? [
                  {
                    term: 'Link',
                    value: (
                      <a href={href} target="_blank" rel="noreferrer noopener" className={linkClasses.link}>
                        {link}
                      </a>
                    ),
                  },
                ]
              : []),
            ...(tags.length > 0
              ? [
                  {
                    term: 'Tags',
                    value: (
                      <span className={classes.tags}>
                        {tags.map((t) => (
                          <Link
                            key={t}
                            to="."
                            search={(prev: object) => ({ ...prev, tag: t, page: undefined }) as never}
                            className={linkClasses.link}
                            aria-label={`Show everything tagged ${t}`}
                          >
                            <StatusBadge tone="neutral">{t}</StatusBadge>
                          </Link>
                        ))}
                      </span>
                    ),
                  },
                ]
              : []),
          ]}
        />
        {at ? (
          <p className={classes.said}>
            Changed by {by}, {absoluteLabel(at)}
          </p>
        ) : null}
      </div>
    </>
  );
}

function Catalog({ clusterNames }: Readonly<{ clusterNames: { value: string; label: string }[] }>) {
  const search = useSearch({ strict: false }) as CatalogSearch;
  const navigate = useNavigate();
  const [filter, setFilter] = useState(search.q ?? '');
  const [describing, setDescribing] = useState<CatalogItem | null>(null);
  const page = search.page ?? 1;
  const query = useCatalog(search, PAGE_SIZE);

  const write = (patch: CatalogSearch) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, page: undefined, ...patch }) });
  const writeFilter = useDebouncedCallback((q: string) => write({ q: q || undefined }), 250);
  // Cancelling first: a write still waiting on the debounce would put the old filter back.
  const clearFilters = () => {
    writeFilter.cancel();
    setFilter('');
    write({ q: undefined, cluster: undefined, type: undefined, tag: undefined, owner: undefined });
  };
  const show = (open: string | undefined, replace = false) =>
    void navigate({ to: '.', replace, search: (prev: Record<string, unknown>) => ({ ...prev, open }) });

  const close = () => {
    focusList(LIST);
    show(undefined);
  };

  const rows = query.data?.items.data ?? [];
  const gaps = query.data?.items.gaps ?? [];
  const opened = rows.find((r) => keyOf(r) === search.open);
  const filtered = Boolean(search.q || search.cluster || search.type || search.tag || search.owner);
  const tags = query.data?.tags ?? [];
  const owners = query.data?.owners ?? [];

  return (
    <>
      <Toolbar
        label="Catalog filters"
        start={
          <>
            <TextInput
              label="Search"
              placeholder="Name, description or tag"
              value={filter}
              onChange={(e) => {
                setFilter(e.currentTarget.value);
                writeFilter(e.currentTarget.value);
              }}
              w="17.5rem"
              size="xs"
            />
            <Select
              label="Show"
              data={[
                { value: 'DESTINATION', label: 'Destinations' },
                { value: 'SUBSCRIPTION', label: 'Subscriptions' },
              ]}
              value={search.type ?? null}
              onChange={(type) => write({ type: (type as CatalogSearch['type']) ?? undefined })}
              placeholder="Everything"
              clearable
              size="xs"
              w="9.5rem"
            />
            <Select
              label="Owner"
              data={[
                { value: 'none', label: 'No owner' },
                ...owners.map((o) => ({ value: o.id, label: o.name })),
                ...(search.owner && search.owner !== 'none' && query.data && !owners.some((o) => o.id === search.owner)
                  ? [{ value: search.owner, label: 'A team that owns nothing here' }]
                  : []),
              ]}
              value={search.owner ?? null}
              onChange={(owner) => write({ owner: owner ?? undefined })}
              placeholder="Anyone"
              searchable
              clearable
              size="xs"
              w="10rem"
            />
            <Select
              label="Tag"
              data={search.tag && !tags.includes(search.tag) ? [search.tag, ...tags] : tags}
              value={search.tag ?? null}
              onChange={(tag) => write({ tag: tag ?? undefined })}
              placeholder="Any"
              searchable
              clearable
              size="xs"
              w="9rem"
            />
            <Select
              label="Cluster"
              data={clusterNames}
              value={search.cluster ?? null}
              onChange={(cluster) => write({ cluster: cluster ?? undefined })}
              placeholder="All clusters"
              searchable
              clearable
              size="xs"
              w="12rem"
            />
          </>
        }
      />
      <ListGapNotice gaps={gaps} named open={query.isSuccess && rows.length === 0 && !filtered} />
      <Split
        detailLabel="The open resource"
        onClose={close}
        detail={
          opened ? (
            <CatalogPane key={keyOf(opened)} item={opened} onDescribe={() => setDescribing(opened)} onClose={close} />
          ) : null
        }
        list={
          <DataTable
            label={LIST}
            openKey={opened && keyOf(opened)}
            onRowClick={(i) => show(keyOf(i))}
            onFollow={(i) => show(keyOf(i), true)}
            storageKey="estate.catalog"
            height="fill"
            columns={COLUMNS}
            data={rows}
            rowKey={keyOf}
            paged={(query.data?.items.count ?? 0) > rows.length}
            cellFilters={{
              kind: (i) =>
                search.type === i.type
                  ? undefined
                  : {
                      label: i.type === 'SUBSCRIPTION' ? 'subscriptions' : 'destinations',
                      apply: () => write({ type: i.type }),
                    },
              tags: ({ description: { tags: own } }) =>
                own.length === 1 && own[0] !== search.tag
                  ? { label: own[0], apply: () => write({ tag: own[0] }) }
                  : undefined,
              owner: ({ owner }) =>
                (owner?.id ?? 'none') === search.owner
                  ? undefined
                  : { label: owner?.name ?? 'what has no owner', apply: () => write({ owner: owner?.id ?? 'none' }) },
              cluster: ({ cluster }) =>
                cluster.id === search.cluster
                  ? undefined
                  : { label: cluster.name, apply: () => write({ cluster: cluster.id }) },
            }}
            loading={query.isPending}
            error={
              query.isError && !query.data ? (
                <ErrorState error={query.error} onRetry={() => void query.refetch()} />
              ) : undefined
            }
            sort={search.sort}
            onSortChange={(sort) => write({ sort })}
            toolbar={{
              end:
                query.data && (rows.length > 0 || gaps.length === 0) ? (
                  <Pager
                    page={page}
                    pageSize={PAGE_SIZE}
                    total={query.data.items.count ?? 0}
                    onChange={(next) => write({ page: next > 1 ? next : undefined })}
                    label="resources"
                  />
                ) : undefined,
            }}
            empty={
              gaps.length > 0 ? (
                <ShortListEmpty
                  gaps={gaps}
                  nouns="destinations or subscriptions"
                  title={filtered ? 'Nothing matches these filters' : undefined}
                  onClearFilters={filtered ? clearFilters : undefined}
                />
              ) : filtered ? (
                <EmptyState kind="filtered" title="Nothing matches these filters" onClearFilters={clearFilters} />
              ) : (
                <EmptyState
                  kind="empty"
                  title="Nothing here yet"
                  description="Topics, queues and groups appear moments after they are created on a cluster you may read."
                />
              )
            }
          />
        }
      />
      {describing ? (
        <DescribeDialog item={describing} where={whereOf(describing)} tags={tags} onClose={() => setDescribing(null)} />
      ) : null}
    </>
  );
}

/** Every topic, queue and group of the clusters the viewer may read: what each is for, and which team owns it. */
export function CatalogPage() {
  const clusters = useClusters();
  return (
    <Page fill>
      <PageHeader title="Catalog" description="What every topic, queue and group is for, and who owns it." />
      {clusters.isError ? (
        <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />
      ) : clusters.data?.length === 0 ? (
        <NoClusters action={<RegisterCluster />} />
      ) : (
        <Catalog clusterNames={(clusters.data ?? []).map((c) => ({ value: c.id, label: c.name }))} />
      )}
    </Page>
  );
}
