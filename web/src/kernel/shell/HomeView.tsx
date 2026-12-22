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
        <PageHeader title="Dashboard" />
        {content.map(({ id, Component }) => (
          <Component key={id} />
        ))}
      </Page>
    </div>
  );
}
