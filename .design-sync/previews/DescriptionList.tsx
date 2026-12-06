import { DescriptionList } from 'rahdar-web';

export const TwoColumns = () => (
  <DescriptionList
    label="Queue details"
    columns={2}
    items={[
      { term: 'Name', value: 'orders.created.billing' },
      { term: 'Durable', value: 'Yes' },
      { term: 'Max consumers', value: '8', hint: 'Set by the address setting orders.#' },
      { term: 'Messages', value: '1,204' },
    ]}
  />
);
