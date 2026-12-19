import { afterEach, describe, expect, it, vi } from 'vitest';

import { stubPasskeys } from '../../test/passkeys.ts';
import { passkeyUnavailableReason } from './webauthn.ts';

const OFF = { available: false, reason: 'Set rahdar.public-url to use passkeys.' };

describe('passkeyUnavailableReason', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('tells a person what an installation without passkeys means for them, and who to ask', () => {
    stubPasskeys({});
    expect(passkeyUnavailableReason(OFF)).toBe('Passkeys are not set up on this installation. Ask an administrator.');
  });

  it('tells an administrator which setting turns them on', () => {
    stubPasskeys({});
    expect(passkeyUnavailableReason(OFF, true)).toBe(
      'Passkeys are not set up on this installation. Set rahdar.public-url to use passkeys.',
    );
  });

  it('claims nothing until the server has said', () => {
    stubPasskeys({});
    expect(passkeyUnavailableReason(undefined)).toBeNull();
  });
});
