import { Text } from '@mantine/core';
import { changesWords } from '../featureEffects.ts';

import { Section } from '../../../ui/Section.tsx';
import { RemedyBlock } from '../../../ui/RemedyBlock.tsx';
import type { FeatureEntryView } from '../api.ts';
import { remedyTitle, stateWord } from '../supportedFeatures.ts';
import classes from '../SupportedFeatures.module.css';

type Group = { title: string; entries: FeatureEntryView[]; explain: 'none' | 'reason' | 'remedy' };

/** One feature as Supported features words it: its label, whether it changes the broker, and its state word. */
function Row({ entry, explain }: Readonly<{ entry: FeatureEntryView; explain: Group['explain'] }>) {
  return (
    <li className={classes.item}>
      <div className={classes.row}>
        <span className={classes.label}>
          {entry.label}
          {entry.access === 'WRITE' ? <span className={classes.changes}> · {changesWords(entry.id)}</span> : null}
        </span>
        <span className={classes.status} data-tone={stateWord(entry).tone}>
          {stateWord(entry).text}
        </span>
      </div>
      {explain !== 'none' && entry.reason ? (
        <div className={classes.detail}>
          <Text size="sm">{entry.reason}</Text>
          {explain === 'remedy' ? (
            <>
              <div className={classes.remedyTitle}>{remedyTitle(entry)}</div>
              <RemedyBlock remedy={entry.remedy} />
            </>
          ) : null}
        </div>
      ) : null}
      {explain === 'remedy' && !entry.reason ? (
        <div className={classes.detail}>
          <RemedyBlock remedy={entry.remedy} />
        </div>
      ) : null}
    </li>
  );
}

/**
 * What the check found each feature to be, before anything is saved: the ones that will light up, the ones this
 * cluster cannot do with the reason and how to turn them on, the ones the account lacks a right for, and the ones not known until the cluster has been
 * used. A feature that belongs to another system is left out; it is not a fact about this cluster. The rows are
 * Supported features' own, so the words match the page the cluster gets once it is registered.
 */
export function FeaturePreview({ features }: Readonly<{ features: FeatureEntryView[] }>) {
  const groups: Group[] = [
    { title: 'Will light up', entries: features.filter((e) => e.state === 'AVAILABLE'), explain: 'reason' },
    { title: 'Not on this cluster', entries: features.filter((e) => e.state === 'UNAVAILABLE'), explain: 'remedy' },
    { title: 'Refused by the broker', entries: features.filter((e) => e.state === 'REFUSED'), explain: 'remedy' },
    { title: 'Not known yet', entries: features.filter((e) => e.state === 'UNKNOWN'), explain: 'reason' },
  ];
  if (groups.every((g) => g.entries.length === 0)) return null;
  return (
    <Section
      title="What this cluster will offer"
      headingLevel={3}
      description="Worked out from what the check found. Nothing is saved until you register the cluster."
    >
      {groups.map((group) =>
        group.entries.length > 0 ? (
          <section key={group.title} className={classes.group} aria-label={group.title}>
            <h4 className={classes.groupTitle}>{group.title}</h4>
            <ul className={classes.list}>
              {group.entries.map((entry) => (
                <Row key={entry.id} entry={entry} explain={group.explain} />
              ))}
            </ul>
          </section>
        ) : null,
      )}
    </Section>
  );
}
