import { useMemo, type ReactElement } from 'react';
import { Button } from '@mantine/core';
import { Link, useSearch } from '@tanstack/react-router';

import { UI_DEMOS } from '../../ui/gallery/demos.tsx';
import { GALLERY, GALLERY_GROUPS, parseGallerySearch } from '../../ui/gallery/registry.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { SHELL_DEMOS } from './DesignSystemViewParts.tsx';
import { NavGroup } from './NavGroup.tsx';
import { NavItem } from './NavItem.tsx';
import classes from './DesignSystemView.module.css';

const DEMOS: Readonly<Record<string, Readonly<Record<string, () => ReactElement>>>> = { ...UI_DEMOS, ...SHELL_DEMOS };

const PAGE = '/design-system';

/**
 * The design system, shown in the product (ADR-0249): every shared part in every state it can reach, built from
 * fixtures, so the page makes no API request and needs no permission. The part and the state are in the address
 * (`?part=&state=`), so a view can be shared and the visual sweep can visit each one.
 */
export function DesignSystemView() {
  const raw = useSearch({ strict: false }) as Record<string, unknown>;
  const search = useMemo(() => parseGallerySearch(raw), [raw]);
  const part = GALLERY.find((candidate) => candidate.id === search.part) ?? GALLERY[0];
  const state = part.states.find((candidate) => candidate.id === search.state) ?? part.states[0];
  const Demo = DEMOS[part.id][state.id];

  return (
    <Page>
      <PageHeader
        title="Design system"
        description="The shared parts and tokens every screen is built from, in every state they can reach."
      />
      <div className={classes.layout}>
        <nav aria-label="Parts" className={classes.list}>
          {GALLERY_GROUPS.map((group) => (
            <NavGroup key={group} label={group}>
              {GALLERY.filter((candidate) => candidate.group === group).map((candidate) => (
                <NavItem
                  key={candidate.id}
                  to={PAGE}
                  search={{ part: candidate.id }}
                  current={candidate.id === part.id}
                  label={candidate.title}
                />
              ))}
            </NavGroup>
          ))}
        </nav>
        <div className={classes.main}>
          <Section title={part.title} description={part.rule}>
            <nav aria-label={`States of ${part.title}`} className={classes.states}>
              {part.states.map((candidate) => (
                <Button
                  key={candidate.id}
                  component={Link}
                  to={PAGE}
                  search={{ part: part.id, state: candidate.id } as never}
                  resetScroll={false}
                  size="xs"
                  variant={candidate.id === state.id ? 'filled' : 'default'}
                  aria-current={candidate.id === state.id ? 'page' : undefined}
                >
                  {candidate.label}
                </Button>
              ))}
            </nav>
            <div className={classes.frame} data-part={part.id} data-state={state.id}>
              <Demo key={`${part.id}/${state.id}`} />
            </div>
          </Section>
        </div>
      </div>
    </Page>
  );
}
