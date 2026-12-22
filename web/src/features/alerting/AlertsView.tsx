import { Tabs } from '@mantine/core';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { TabsRow } from '../../kernel/operations/TabsRow.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { useFiringAlerts } from './api.ts';
import { FiringPanel } from './FiringPanel.tsx';
import { HistoryPanel } from './HistoryPanel.tsx';
import { MaintenanceNotice, MaintenancePanel } from './MaintenancePanel.tsx';
import { RulesPanel } from './RulesPanel.tsx';

/** Firing alerts, history, and rule management for one cluster (alerting spec). */
export function AlertsView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as { tab?: string };
  const navigate = useNavigate();

  const firing = useFiringAlerts(clusterId);

  const tab = search.tab ?? 'firing';
  const setTab = (v: string | null) =>
    navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, tab: v ?? undefined }) });

  return (
    <Page>
      <PageHeader title="Alerts" />

      <MaintenanceNotice clusterId={clusterId} />

      <Tabs value={tab} onChange={setTab}>
        <TabsRow>
          <Tabs.Tab value="firing">Firing{firing.data?.length ? ` (${firing.data.length})` : ''}</Tabs.Tab>
          <Tabs.Tab value="history">History</Tabs.Tab>
          <Tabs.Tab value="rules">Rules</Tabs.Tab>
          <Tabs.Tab value="maintenance">Maintenance</Tabs.Tab>
        </TabsRow>

        <Tabs.Panel value="firing" pt="var(--as-space-controls)" keepMounted={false}>
          <FiringPanel clusterId={clusterId} />
        </Tabs.Panel>
        <Tabs.Panel value="history" pt="var(--as-space-controls)" keepMounted={false}>
          <HistoryPanel clusterId={clusterId} />
        </Tabs.Panel>
        {/* Kept, so a rule half written is still there after a look at what is firing. */}
        <Tabs.Panel value="rules">
          <RulesPanel clusterId={clusterId} />
        </Tabs.Panel>
        <Tabs.Panel value="maintenance" pt="var(--as-space-controls)" keepMounted={false}>
          <MaintenancePanel clusterId={clusterId} />
        </Tabs.Panel>
      </Tabs>
    </Page>
  );
}
