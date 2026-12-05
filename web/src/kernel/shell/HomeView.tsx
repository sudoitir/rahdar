import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { useSlot } from '../slots.ts';
import classes from './Views.module.css';

/** The estate's Dashboard, the landing page: what the features contribute for it (`estate.dashboard`). */
export function HomeView() {
  const content = useSlot('estate.dashboard');
  return (
    <div className={classes.page}>
      <Page>
        <PageHeader
          title="Dashboard"
          description="What needs attention across every cluster you may read, then the totals, the estate over time and each system's clusters."
        />
        {content.map(({ id, Component }) => (
          <Component key={id} />
        ))}
      </Page>
    </div>
  );
}
