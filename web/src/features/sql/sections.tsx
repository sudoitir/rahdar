import { SectionDescription } from '../../ui/Section.tsx';
import { IndexSubscriptions } from './IndexSubscriptions.tsx';

/** Settings section: which subscriptions Message search keeps a searchable copy of. */
export function IndexSection() {
  return (
    <>
      <SectionDescription>
        Keeps a searchable copy of messages, bodies included, after they are consumed.
      </SectionDescription>
      <IndexSubscriptions />
    </>
  );
}
