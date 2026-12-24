import { useEffect, useState } from 'react';

import type { PaletteGroup, PaletteSource } from '../../kernel/feature.ts';
import { SubscriptionPalette } from './SubscriptionPalette.tsx';
import { ActionPalette } from './ActionPalette.tsx';
import { ResourcePalette } from './ResourcePalette.tsx';

/** The palette's groups for this feature: what can be done to a subscription, the subscriptions that match, then the offer to search the live views. */
export const ResourcesPalette: PaletteSource = (props) => {
  const { report } = props;
  const [subscriptions, setSubscriptions] = useState<PaletteGroup[]>([]);
  const [actions, setActions] = useState<PaletteGroup[]>([]);
  const [live, setLive] = useState<PaletteGroup[]>([]);
  useEffect(() => report([...actions, ...subscriptions, ...live]), [actions, subscriptions, live, report]);
  return (
    <>
      <ActionPalette {...props} report={setActions} />
      <SubscriptionPalette {...props} report={setSubscriptions} />
      <ResourcePalette {...props} report={setLive} />
    </>
  );
};
