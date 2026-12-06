import { Toolbar, TextInput, Select, Button } from 'rahdar-web';

export const FiltersAndActions = () => (
  <Toolbar
    label="Queue filters"
    start={
      <>
        <TextInput aria-label="Filter queues" placeholder="Filter by name" size="xs" />
        <Select aria-label="Routing type" size="xs" data={['Any routing type', 'Anycast', 'Multicast']} defaultValue="Any routing type" />
      </>
    }
    end={<Button variant="default" size="xs">Refresh</Button>}
  />
);
