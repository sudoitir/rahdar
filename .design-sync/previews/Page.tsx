import { Page, PageHeader, Section, Stat, Group } from 'rahdar-web';

export const Overview = () => (
  <Page>
    <PageHeader title="Queues" description="Every queue on the connected cluster, with its backlog and consumers." />
    <Section title="Health" description="Read from the last scrape, 12 seconds ago.">
      <Group gap="xl">
        <Stat label="Queues" value="248" />
        <Stat label="Backlog" value="1,204" unit="msg" />
        <Stat label="Consumers" value="96" />
      </Group>
    </Section>
  </Page>
);
