import '@testing-library/jest-dom/vitest';
import { afterEach, beforeAll } from 'vitest';
import { cleanup, configure } from '@testing-library/react';

// The same style sheets and fonts the application loads (main.tsx), so a browser test lays out what a
// viewer sees. Nothing is wrapped globally: a test renders its own providers and does its own
// data passing, and there is no network mock because there is no network (ADR-0165).
import '../styles.ts';

import { installDefaultPolicy } from '../ui/trustedTypes.ts';

// What main.tsx does before it renders; a test renders without main.tsx.
installDefaultPolicy();

// A face downloads when text first uses it, so `document.fonts.ready` alone would resolve before the
// bundled typefaces had been asked for. Ask for the weights the console draws, then wait.
beforeAll(async () => {
  // Testing Library turns React's `act` environment on, and React then warns about every update the
  // browser makes by itself (a resize observer, a frame). Nothing here is driven by `act`.
  Reflect.set(globalThis, 'IS_REACT_ACT_ENVIRONMENT', false);
  await Promise.all(
    ['400', '600'].flatMap((weight) =>
      ['Rahdar Sans', 'Rahdar Name', 'Rahdar Mono'].map((family) =>
        document.fonts.load(`${weight} 1rem "${family}"`, 'Aa0'),
      ),
    ),
  );
  await document.fonts.ready;
});

afterEach(cleanup);

// As in setup.ts: the first test of a file loads the app's screens, which takes longer than Testing Library's 1 s on a
// busy machine. It bounds only a wait that never ends.
configure({ asyncUtilTimeout: 8_000 });
