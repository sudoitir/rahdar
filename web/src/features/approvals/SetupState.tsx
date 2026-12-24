import { Button, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { LoadingState } from '../../ui/LoadingState.tsx';
import { useGatedTypes, usePlaces, usePolicyPreview } from './api.ts';
import { Blocker } from './parts.tsx';
import classes from './Policies.module.css';
import { templates } from './policy.ts';

/**
 * No policy yet: what is missing before the first one can be created, then the policies to start from. The server is
 * asked whether it would take one, so what is missing is said before anybody writes anything. `approvers` is how many
 * people could approve then, when that is known.
 */
export function SetupState({ approvers }: Readonly<{ approvers?: number | null }>) {
  const places = usePlaces();
  const types = useGatedTypes();
  const starts = templates(places, types.data);
  // Access changes name no place and no type, so nothing but the installation itself can stand in the way.
  // It needs a name like any other, or the server refuses that before it looks at the installation.
  const { title, draft } = starts.find((start) => start.id === 'access')!;
  const probe = usePolicyPreview({ kind: 'create', policy: { ...draft, name: title } });

  const people = approvers === 1 ? '1 person could approve.' : `${approvers} people could approve.`;

  if (places.loading || probe.isPending) return <LoadingState label="Checking what is needed" blockSize="16rem" />;
  return (
    <>
      <p className={classes.lead}>
        No change needs a second person.
        {/* What is missing says the number itself. */}
        {approvers == null || probe.isError ? null : <span className={classes.leadMore}> {people}</span>}
      </p>
      {probe.isError ? <Blocker error={probe.error} onRetry={() => void probe.refetch()} /> : null}
      <Text size="sm" c="dimmed">
        Start from one of these and adjust it.
      </Text>
      <ul className={classes.starts} aria-label="Policies to start from">
        {starts.map((start) => (
          <li key={start.id}>
            <Link to="/admin/approvals/new" search={{ from: start.id } as never} className={classes.start}>
              <span className={classes.startTitle}>{start.title}</span>
              <span className={classes.startAbout}>{start.about}</span>
            </Link>
          </li>
        ))}
      </ul>
      <div>
        <Button component={Link} to="/admin/approvals/new" variant="default" size="xs">
          Write your own
        </Button>
      </div>
    </>
  );
}
