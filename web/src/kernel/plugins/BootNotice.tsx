import { useEffect } from 'react';

import { branding } from '../../branding.ts';
import { notify } from '../../ui/notify.ts';
import { bootState } from './boot.ts';

/**
 * Says once, after the page starts, when it started without something it tried to load: the
 * manifest (plugins are then missing too), or a plugin's screens. Rahdar's own screens are there
 * either way; this is so the gap is stated rather than discovered.
 */
export function BootNotice() {
  useEffect(() => {
    const { manifestError, failures } = bootState();
    if (manifestError) {
      notify.standing({
        id: 'boot-manifest',
        warning: true,
        title: 'Started without plugins',
        message: `The installation manifest could not be read (${manifestError}), so no plugin screens were loaded. Reload to try again.`,
      });
    } else if (failures.size > 0) {
      notify.standing({
        id: 'boot-plugins',
        warning: true,
        title:
          failures.size === 1
            ? 'A plugin could not show its screens'
            : `${failures.size} plugins could not show their screens`,
        message: `${[...failures.keys()].join(', ')}. The rest of ${branding.productShortName} is unaffected; their addresses explain why.`,
      });
    }
  }, []);
  return null;
}
