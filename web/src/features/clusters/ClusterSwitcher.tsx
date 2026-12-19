import { useEffect, useState, type ComponentType, type ReactNode } from 'react';
import { ColorSwatch, Combobox, useCombobox } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import {
  IconAlertOctagon,
  IconAlertTriangle,
  IconCheck,
  IconCircleCheck,
  IconHelpCircle,
  IconLayoutList,
  IconPlus,
  IconSelector,
} from '@tabler/icons-react';
import { useNavigate } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { sameViewOn, useCurrentView } from '../../kernel/nav/currentView.ts';
import { useLastPlace } from '../../kernel/shell/lastPlace.ts';
import { useTitleParts } from '../../kernel/shell/pageTitle.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { useTruncated } from '../../ui/useTruncated.ts';
import {
  clusterOptions,
  useCluster,
  useClusters,
  useEnvironments,
  type ClusterSummary,
  type EnvironmentView,
} from './api.ts';
import { HEALTH_WORD } from './clusterHealth.ts';
import styles from './ClusterSwitcher.module.css';

const REGISTER = 'register';
const RETRY = 'retry';
const ALL = 'all';

type IconType = ComponentType<{ className?: string; 'aria-hidden'?: boolean }>;

/** Health in words, with an icon that says it again; colour only emphasises a fault. */
const HEALTH: Record<ClusterSummary['health'], { word: string; Icon: IconType; tone?: 'warning' | 'danger' }> = {
  OK: { word: HEALTH_WORD.OK, Icon: IconCircleCheck },
  DEGRADED: { word: HEALTH_WORD.DEGRADED, Icon: IconAlertTriangle, tone: 'warning' },
  CRITICAL: { word: HEALTH_WORD.CRITICAL, Icon: IconAlertOctagon, tone: 'danger' },
  UNKNOWN: { word: 'Not yet contacted', Icon: IconHelpCircle },
};

interface Entry {
  cluster: ClusterSummary;
  environment: EnvironmentView | null;
}

const nodes = (count: number) => `${count} node${count === 1 ? '' : 's'}`;

/** The environment's colour is the administrator's own mark; the name beside it carries the meaning. */
const colourOf = (environment: EnvironmentView) => environment.colour ?? 'var(--as-border)';

/** Icon and word; `compact` (the trigger) drops the word at 200% zoom and keeps the icon. */
function Health({ level, compact = false }: Readonly<{ level: ClusterSummary['health']; compact?: boolean }>) {
  const { word, Icon, tone } = HEALTH[level];
  return (
    <span className={styles.health} data-tone={tone}>
      <Icon className={styles.icon} aria-hidden />
      <span className={compact ? styles.secondary : undefined}>{word}</span>
    </span>
  );
}

function Swatch({ environment }: Readonly<{ environment: EnvironmentView }>) {
  return <ColorSwatch component="span" color={colourOf(environment)} size="0.625rem" />;
}

/** A name that ends in an ellipsis when it must, and says its full text as a title only then. */
function Name({ text, className }: Readonly<{ text: string; className?: string }>) {
  const { ref, truncated } = useTruncated<HTMLSpanElement>(text);
  return (
    <span
      ref={ref}
      className={`${styles.name} ${styles.ellipsis} ${className ?? ''}`}
      title={truncated ? text : undefined}
    >
      {text}
    </span>
  );
}

/** The environments in their order, each with the entries matching `query`; clusters of no environment last. */
function grouped(clusters: ClusterSummary[], environments: EnvironmentView[], query: string) {
  const byId = new Map(environments.map((environment) => [environment.id, environment]));
  const needle = query.trim().toLowerCase();
  const entries: Entry[] = clusters
    .map((cluster) => ({ cluster, environment: byId.get(cluster.environmentId ?? '') ?? null }))
    .filter(({ cluster, environment }) =>
      `${cluster.name} ${environment?.name ?? ''} ${HEALTH[cluster.health].word}`.toLowerCase().includes(needle),
    )
    .sort((a, b) => a.cluster.name.localeCompare(b.cluster.name, undefined, { numeric: true }));
  const ordered = [...environments].sort((a, b) => a.sortOrder - b.sortOrder);
  return [...ordered, null]
    .map((environment) => ({
      environment,
      entries: entries.filter((entry) => entry.environment?.id === environment?.id),
    }))
    .filter((group) => group.entries.length > 0);
}

/** What the trigger shows and says, from what is known: a cluster, the estate, or neither of them reliably. */
interface Face {
  label: string;
  content: ReactNode;
}

function clusterFace({ cluster, environment }: Entry): Face {
  const parts = [`Cluster ${cluster.name}`, environment?.name, nodes(cluster.nodeCount), HEALTH[cluster.health].word];
  return {
    label: `${parts.filter(Boolean).join(', ')}. Switch cluster`,
    content: (
      <>
        {environment ? <Swatch environment={environment} /> : null}
        <Name text={cluster.name} />{' '}
        {environment ? (
          <>
            <span className={`${styles.dim} ${styles.environmentName} ${styles.secondary}`}>{environment.name}</span>
            {/* Between the environment and the count only: with no environment nothing is left dangling. */}
            <span className={`${styles.dim} ${styles.secondary}`} aria-hidden>
              ·
            </span>{' '}
          </>
        ) : null}
        <span className={`${styles.dim} ${styles.count} ${styles.secondary}`}>{nodes(cluster.nodeCount)}</span>{' '}
        <Health level={cluster.health} compact />
      </>
    ),
  };
}

const ESTATE_NAME = <span className={styles.name}>All clusters</span>;

/**
 * The way between places (`shell.context`, in the header after the brand): one box of one height showing the place
 * the address is under, opening a searchable list of every cluster, grouped by environment, with registration at
 * its end (ADR-0270). Outside a cluster it says "All clusters", and choosing a cluster opens the view and filters
 * last left on it (ADR-0235). Inside one, choosing another keeps the view (ADR-0109): comparing Subscriptions on
 * two clusters is a choice and a click.
 *
 * It is the one way to pick a cluster. The box is as tall and as wide whether it loads, shows a cluster or the
 * estate, or the list failed, so nothing beside it moves when the clusters arrive.
 */
export function ClusterSwitcher() {
  const clusters = useClusters();
  const environments = useEnvironments();
  const view = useCurrentView();
  const titleParts = useTitleParts();
  // From the estate, a cluster opens where the operator last left it.
  const place = useLastPlace();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { can, loading: grantsLoading } = useCan();
  // The list failing is the one time the cluster's own detail names the trigger.
  const detail = useCluster(clusters.isError ? (view?.clusterId ?? null) : null);
  const [search, setSearch] = useState('');
  const combobox = useCombobox({
    onDropdownOpen: () => {
      combobox.focusSearchInput();
      combobox.selectFirstOption();
    },
    onDropdownClose: (source) => {
      combobox.resetSelectedOption();
      setSearch('');
      // Escape and Tab leave the list where the operator was; a click elsewhere leaves focus there.
      if (source === 'keyboard') combobox.focusTarget();
    },
  });

  // Enter chooses what the keyboard's cursor is on, so after the list narrows the cursor goes to its first match.
  const { selectFirstOption } = combobox;
  useEffect(() => {
    selectFirstOption();
  }, [search, selectFirstOption]);

  // The box is held while the list loads, at the size it has with a cluster in it.
  if (clusters.isPending) {
    return (
      <div className={styles.trigger} data-loading>
        <LoadingState label="Loading clusters" variant="inline" />
      </div>
    );
  }

  const all = clusters.data ?? [];
  const groups = grouped(all, environments.data ?? [], search);
  // With no environment defined, every cluster is in the one unnamed group: a "No environment" heading over the whole
  // list would say nothing the operator can act on.
  const labelled = (environments.data ?? []).length > 0;
  const current = all.find((cluster) => cluster.id === view?.clusterId);
  const entry: Entry | undefined = current && {
    cluster: current,
    environment: environments.data?.find((environment) => environment.id === current.environmentId) ?? null,
  };

  let face: Face = { label: 'All clusters. Switch cluster', content: ESTATE_NAME };
  if (entry) {
    face = clusterFace(entry);
  } else if (clusters.isError && view) {
    const name = detail.data?.name ?? titleParts.cluster ?? 'Unknown cluster';
    face = {
      label: `Cluster ${name}, health unknown. Switch cluster`,
      content: (
        <>
          <Name text={name} />
          <span className={styles.health}>
            <IconHelpCircle className={styles.icon} aria-hidden />
            <span className={styles.secondary}>Health unknown</span>
          </span>
        </>
      ),
    };
  } else if (clusters.isError) {
    face = {
      label: 'All clusters, clusters could not be loaded. Switch cluster',
      content: (
        <>
          {ESTATE_NAME}
          <IconAlertTriangle className={`${styles.icon} ${styles.warn}`} aria-hidden />
        </>
      ),
    };
  } else if (view) {
    // Deleted, or no longer readable: the page itself shows its own error.
    const name = titleParts.cluster ?? 'Unknown cluster';
    face = {
      label: `${name}. Switch cluster`,
      content: (
        <>
          <Name text={name} className={styles.dim} />
          <IconHelpCircle className={`${styles.icon} ${styles.dim}`} aria-hidden />
        </>
      ),
    };
  }

  function choose(value: string) {
    combobox.closeDropdown();
    // Back on the trigger first: a hidden list cannot hold focus.
    combobox.targetRef.current?.focus();
    if (value === REGISTER) void navigate({ to: '/clusters/new' });
    else if (value === RETRY) void clusters.refetch();
    else if (value === ALL) void navigate({ to: '/' });
    else if (!view && place?.clusterId === value) void navigate({ to: place.to, search: place.search as never });
    else {
      const target = all.find((c) => c.id === value);
      void navigate({ to: sameViewOn(value, view, target?.features) });
    }
  }

  // Entering a cluster paints at once when its detail is already in the cache (ADR-0270).
  const prefetch = (clusterId: string | null | undefined) => {
    if (clusterId) void queryClient.prefetchQuery(clusterOptions(clusterId));
  };
  const prefetchCursor = () =>
    setTimeout(() => {
      const cursor = document.querySelector('[data-combobox-selected][data-cluster]');
      prefetch(cursor?.getAttribute('data-cluster'));
    }, 0);

  let empty: string | null = null;
  if (clusters.isError) empty = `Clusters could not be loaded. ${clusters.error.message}`;
  else if (all.length === 0) empty = 'No clusters are registered yet.';
  else if (groups.length === 0) empty = `No cluster matches "${search.trim()}".`;
  const denied = !grantsLoading && !can('cluster:write');

  return (
    <Combobox
      store={combobox}
      onOptionSubmit={choose}
      width="max-content"
      position="bottom-start"
      offset={4}
      classNames={{ dropdown: styles.dropdown, search: styles.search, option: styles.row }}
    >
      {/* The target's own props would clear `aria-expanded`: it is given here, where they are merged last. */}
      <Combobox.Target targetType="button" {...{ 'aria-expanded': combobox.dropdownOpened }}>
        <button
          type="button"
          className={styles.trigger}
          aria-label={face.label}
          onClick={() => combobox.toggleDropdown()}
        >
          {face.content}
          <IconSelector className={`${styles.icon} ${styles.selector}`} aria-hidden />
        </button>
      </Combobox.Target>
      <Combobox.Dropdown>
        <Combobox.Search
          value={search}
          onChange={(event) => setSearch(event.currentTarget.value)}
          placeholder="Search clusters"
          aria-label="Search clusters"
          onKeyDown={(event) => {
            if (event.key === 'Tab') {
              event.preventDefault();
              combobox.closeDropdown('keyboard');
            } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
              prefetchCursor();
            }
          }}
        />
        <Combobox.Options aria-label="Clusters">
          {search.trim() === '' ? (
            <Combobox.Option value={ALL} className={styles.all} active={!view} aria-selected={!view}>
              <IconLayoutList className={styles.icon} aria-hidden />
              <span className={styles.option}>
                <span className={styles.name}>All clusters</span>
                <span className={styles.dim}>The estate's Dashboard</span>
              </span>
            </Combobox.Option>
          ) : null}
          {groups.map(({ environment, entries }) => (
            <Combobox.Group
              key={environment?.id ?? 'none'}
              label={
                labelled ? (
                  <span className={styles.groupLabel}>
                    {environment ? (
                      <>
                        <Swatch environment={environment} />
                        {environment.name}
                      </>
                    ) : (
                      'No environment'
                    )}
                  </span>
                ) : undefined
              }
            >
              {entries.map(({ cluster }) => (
                <Combobox.Option
                  key={cluster.id}
                  value={cluster.id}
                  data-cluster={cluster.id}
                  active={cluster.id === current?.id}
                  aria-selected={cluster.id === current?.id}
                  onPointerEnter={() => prefetch(cluster.id)}
                >
                  <span className={styles.option}>
                    <span className={styles.line}>
                      <span className={`${styles.name} ${styles.ellipsis}`}>{cluster.name}</span>
                      {cluster.id === current?.id ? <IconCheck className={styles.icon} aria-hidden /> : null}
                      <span className={`${styles.dim} ${styles.count}`}>{nodes(cluster.nodeCount)}</span>
                    </span>
                    <Health level={cluster.health} />
                  </span>
                </Combobox.Option>
              ))}
            </Combobox.Group>
          ))}
          {empty ? <Combobox.Empty>{empty}</Combobox.Empty> : null}
          {clusters.isError ? <Combobox.Option value={RETRY}>Try again</Combobox.Option> : null}
          <Combobox.Option value={REGISTER} className={styles.register} disabled={denied}>
            <IconPlus className={styles.icon} aria-hidden />
            <span className={styles.option}>
              <span className={styles.name}>Register cluster</span>
              {denied ? <span className={styles.dim}>Needs the cluster:write permission</span> : null}
            </span>
          </Combobox.Option>
        </Combobox.Options>
      </Combobox.Dropdown>
    </Combobox>
  );
}
