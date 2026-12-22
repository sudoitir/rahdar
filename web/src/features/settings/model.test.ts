import { describe, expect, it } from 'vitest';

import { besideField, boundsText, plainDuration } from './model.ts';

describe('plainDuration', () => {
  it.each([
    ['PT5S', '5s'],
    ['PT10M', '10m'],
    ['PT1H30M', '90m'],
    ['PT72H', '3d'],
    ['P7D', '7d'],
    ['PT0.25S', '250ms'],
    ['PT0S', '0s'],
  ])('writes %s as the field asks for it, %s', (iso, plain) => {
    expect(plainDuration(iso)).toBe(plain);
  });

  it.each(['5s', '72h', 'forever', '0', 'P', '0 0 3 * * *'])('keeps %s', (value) => {
    expect(plainDuration(value)).toBe(value);
  });
});

describe('besideField', () => {
  it('drops the key the server names and makes a sentence of the rest', () => {
    expect(besideField('gate.max-hold', 'gate.max-hold must be between 1m and 365d')).toBe(
      'Must be between 1m and 365d.',
    );
  });

  it('leaves a message that does not start with the key as it is', () => {
    expect(besideField('gate.max-hold', 'Not a duration.')).toBe('Not a duration.');
  });
});

describe('boundsText', () => {
  it('says the range a whole number takes', () => {
    expect(boundsText({ kind: 'INT', min: '1', max: null })).toBe('A whole number, at least 1.');
    expect(boundsText({ kind: 'INT', min: '10', max: '500' })).toBe('A whole number from 10 to 500.');
  });

  it('says the range a duration takes, and when forever is allowed', () => {
    expect(boundsText({ kind: 'DURATION', min: '5s', max: '24h' })).toBe('From 5s to 24h.');
    expect(boundsText({ kind: 'DURATION', min: '1h', max: 'forever' })).toBe(
      'At least 1h. Enter forever for no limit.',
    );
    expect(boundsText({ kind: 'DURATION_OR_OFF', min: null, max: '7d' })).toBe('At most 7d.');
    expect(boundsText({ kind: 'DURATION', min: null, max: null })).toBe('');
  });

  it('says nothing for kinds without bounds', () => {
    expect(boundsText({ kind: 'CRON', min: null, max: null })).toBe('');
  });
});
