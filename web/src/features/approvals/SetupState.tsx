import { useId, useState, type ReactNode } from 'react';
import { Button, Group, Radio } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useServerNow } from '../../kernel/time/time.ts';
import { formatNumber } from '../../ui/number.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Section } from '../../ui/Section.tsx';
import { WithSide } from '../../ui/WithSide.tsx';
import { useActivity, useGatedTypes, usePlaces, usePolicyPreview, useTrials } from './api.ts';
import { Blocker } from './parts.tsx';
import a11y from '../../ui/a11y.module.css';
import classes from './Setup.module.css';
import { templates } from './policy.ts';
import { heldText, inPeriod, isUnknown, triedOf, type Tried } from './tried.ts';
import { TriedOn } from './Tried.tsx';

function Step({
  title,
  done = false,
  now = false,
  children,
}: Readonly<{ title: string; done?: boolean; now?: boolean; children: ReactNode }>) {
  return (
    <li className={classes.step} data-at={done ? 'done' : now ? 'now' : 'ahead'}>
      <Section title={title} headingLevel={3}>
        {children}
      </Section>
    </li>
  );
}

/** How many it would have held; without sizes that is not known, and it will be once approvals are on. */
function Count({ id, tried, now }: Readonly<{ id: string; tried: Tried; now: number }>) {
  if (isUnknown(tried)) {
    return (
      <span id={id} className={classes.count}>
        <span>{tried.sized ? 'Unknown until sizes are recorded' : 'Unknown'}</span>
      </span>
    );
  }
  return (
    <span id={id} className={classes.count}>
      {heldText(tried)} <span>{inPeriod(tried, now)}</span>
    </span>
  );
}

/**
 * No policy yet: who can approve, what to hold first, and the policy, one after the other. The server is asked whether it
 * would take one, so what is missing is said before anybody writes anything; and beside the choice stands what it would
 * have held lately.
 */
export function SetupState({
  approvers,
  breakGlass = false,
}: Readonly<{ approvers?: number | null; breakGlass?: boolean }>) {
  const places = usePlaces();
  const types = useGatedTypes();
  const activity = useActivity();
  const starts = templates(places, types.data);
  const trials = useTrials(starts.map((start) => start.draft));
  const now = useServerNow(30_000);
  const ids = useId();
  const [chosen, setChosen] = useState(starts[0].id);
  // Access changes name no place and no type, so nothing but the installation itself can stand in the way.
  // It needs a name like any other, or the server refuses that before it looks at the installation.
  const { title, draft } = starts.find((start) => start.id === 'access')!;
  const probe = usePolicyPreview({ kind: 'create', policy: { ...draft, name: title } });
  const start = starts.find(({ id }) => id === chosen)!;

  if (places.loading || probe.isPending || activity.isPending || trials.isPending) {
    return <LoadingState label="Checking what is needed" blockSize="24rem" />;
  }
  const ready = !probe.isError;
  const people = activity.data?.approvers ?? [];
  const tried = trials.data ? starts.map(({ draft: rule }, i) => triedOf(trials.data, i, rule)) : [];
  const own = tried[starts.indexOf(start)];
  // Without the counts the way to the first policy is still open.
  const failed = [activity, trials].filter(({ data }) => data === undefined);
  const side = (
    <>
      {own ? <TriedOn tried={own} /> : null}
      {failed.length > 0 ? (
        <ErrorState error={failed[0].error} onRetry={() => failed.forEach((query) => void query.refetch())} />
      ) : null}
    </>
  );
  return (
    <>
      <p className={classes.lead}>
        Approvals are off. <span>Every change runs at once.</span>
      </p>
      <div className={classes.contained}>
        <WithSide sideLabel="Tried on the latest changes" side={side}>
          <ol className={classes.steps}>
            <Step title="Two people who can approve" done={ready} now={!ready}>
              {ready ? (
                <p className={classes.text}>
                  {people.length > 0 && people.length <= 4
                    ? people.map(({ username }) => username).join(', ')
                    : `${formatNumber(approvers ?? people.length)} people can.`}
                </p>
              ) : (
                <Blocker error={probe.error} onRetry={() => void probe.refetch()} />
              )}
            </Step>
            <Step title="What to hold first" now={ready}>
              <Radio.Group
                label="What to hold first"
                labelProps={{ className: a11y.visuallyHidden }}
                value={chosen}
                onChange={setChosen}
              >
                <div className={classes.choices}>
                  {starts.map(({ id, title: name, about }, i) => (
                    <Radio.Card
                      key={id}
                      value={id}
                      className={classes.choice}
                      aria-labelledby={`${ids}${id}-name`}
                      aria-describedby={`${ids}${id}-about${tried[i] ? ` ${ids}${id}-count` : ''}`}
                    >
                      <Radio.Indicator />
                      <span className={classes.what}>
                        <span id={`${ids}${id}-name`} className={classes.name}>
                          {name}
                        </span>
                        <span id={`${ids}${id}-about`} className={classes.about}>
                          {about}
                        </span>
                      </span>
                      {tried[i] ? <Count id={`${ids}${id}-count`} tried={tried[i]} now={now} /> : null}
                    </Radio.Card>
                  ))}
                </div>
              </Radio.Group>
            </Step>
            <Step title="Review and create">
              <p className={classes.text}>
                {breakGlass
                  ? 'It holds nothing while break-glass is on.'
                  : 'From then on, a change to the policies or to who may approve waits too.'}
              </p>
              <Group gap="xs">
                <Button component={Link} to="/admin/approvals/new" search={{ from: chosen } as never}>
                  Review the policy
                </Button>
                <Button component={Link} to="/admin/approvals/new" variant="default">
                  Write your own
                </Button>
              </Group>
            </Step>
          </ol>
        </WithSide>
      </div>
    </>
  );
}
