import { Section, DescriptionList, Button } from 'rahdar-web';

const items = [
  { term: 'Address', value: 'orders.created' },
  { term: 'Routing type', value: 'Multicast' },
  { term: 'Messages', value: '1,204' },
  { term: 'Created', value: '2026-11-18 09:42' },
];

export const Plain = () => (
  <Section title="Details" description="What this address is and where it routes.">
    <DescriptionList items={items} columns={2} label="Address details" />
  </Section>
);

export const CardWithAction = () => (
  <Section title="Retention" variant="card" actions={<Button variant="default" size="xs">Edit</Button>}>
    <DescriptionList items={items.slice(0, 2)} label="Retention" />
  </Section>
);
