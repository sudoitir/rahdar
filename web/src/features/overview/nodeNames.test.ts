import { expect, it } from 'vitest';

import { nodeNamer } from './nodeNames.ts';

const written = (...names: string[]) => names.map(nodeNamer(names));

it('leaves out the port that every node has, and no other', () => {
  expect(written('artemis-primary:61616', 'artemis-backup:61616')).toEqual(['artemis-primary', 'artemis-backup']);
  expect(written('localhost:61616', 'localhost:61617')).toEqual(['localhost:61616', 'localhost:61617']);
  expect(written('a:61616', 'b')).toEqual(['a:61616', 'b']);
  expect(written('rabbit@rabbitmq-1', 'rabbit@rabbitmq-2')).toEqual(['rabbit@rabbitmq-1', 'rabbit@rabbitmq-2']);
  expect(written('[fe80::1]:61616', '[fe80::2]:61616')).toEqual(['[fe80::1]', '[fe80::2]']);
  expect(written('fe80::a:1', 'fe80::b:1')).toEqual(['fe80::a:1', 'fe80::b:1']);
});
