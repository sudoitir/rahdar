import { describe, expect, it } from 'vitest';

import { NOTES_KIND, notesDetail } from '../../../test/pluginClusters.ts';
import {
  connectionOf,
  durationOf,
  durationWords,
  fieldKey,
  NOTHING_STORED,
  pathOf,
  problemsOf,
  shownFields,
  valuesOf,
} from './kindForm.ts';

const stored = { names: ['auth.clientSecret'], lost: false };
const oauth = 'oauth2-client-credentials';

describe('kindForm', () => {
  it('opens a new cluster with the defaults of its fields', () => {
    const values = valuesOf(NOTES_KIND);
    expect(values.authType).toBe('none');
    expect(values.fields).toMatchObject({ address: '', timeout: '30s', archive: false });
  });

  it('sends what is on screen and nothing else', () => {
    const values = valuesOf(NOTES_KIND);
    values.fields.address = ' https://notes.example.com ';
    values.fields[fieldKey('auth.clientSecret')] = 'typed before the sign-in was changed';
    values.fields.archiveKey = 'typed before the archive was turned off';
    const sent = connectionOf(NOTES_KIND, values, NOTHING_STORED);
    expect(Object.keys(sent.config)).toEqual(['address', 'timeout', 'archive']);
    expect(sent.config.timeout).toBe('PT30S');
    expect(sent.secrets).toEqual({});
  });

  it('shows a field while the one it depends on has the value', () => {
    const values = valuesOf(NOTES_KIND);
    expect(shownFields(NOTES_KIND, values).own.map((f) => f.name)).not.toContain('archiveKey');
    values.fields.archive = true;
    expect(shownFields(NOTES_KIND, values).own.map((f) => f.name)).toContain('archiveKey');
  });

  it('keeps a stored secret by not naming it, and never puts one into the form', () => {
    const values = valuesOf(NOTES_KIND, notesDetail());
    expect(values.fields[fieldKey('auth.clientSecret')]).toBe('');
    expect(problemsOf(NOTES_KIND, values, stored)).toEqual({});
    expect(connectionOf(NOTES_KIND, values, stored).secrets).toEqual({});
  });

  it('names a stored secret that is to go', () => {
    const values = valuesOf(NOTES_KIND, notesDetail());
    values.fields.archive = true;
    values.dropped.archiveKey = true;
    const sent = connectionOf(NOTES_KIND, values, { names: ['auth.clientSecret', 'archiveKey'], lost: false });
    expect(sent.secrets).toEqual({ archiveKey: '' });
  });

  it('asks for every required secret when the stored ones cannot be opened, and names the optional ones', () => {
    const values = valuesOf(NOTES_KIND, notesDetail({ secretsSet: null }));
    values.fields.archive = true;
    const lost = { names: [], lost: true };
    expect(problemsOf(NOTES_KIND, values, lost)).toHaveProperty(['fields.auth:clientSecret']);
    expect(connectionOf(NOTES_KIND, values, lost).secrets).toEqual({ archiveKey: '' });
  });

  it('says what is missing or wrong on its field', () => {
    const values = { ...valuesOf(NOTES_KIND), authType: oauth };
    values.fields.address = 'notes.example.com';
    expect(problemsOf(NOTES_KIND, values, NOTHING_STORED)).toMatchObject({
      name: 'Enter a name.',
      'fields.address': expect.stringContaining('whole address'),
      'fields.auth:clientId': 'Enter the client id.',
    });
  });

  it('finds the field a refusal names, and knows when it is not on screen', () => {
    const values = { ...valuesOf(NOTES_KIND), authType: oauth };
    expect(pathOf(NOTES_KIND, values, 'auth.tokenUrl')).toBe('fields.auth:tokenUrl');
    expect(pathOf(NOTES_KIND, values, 'config.address')).toBe('fields.address');
    expect(pathOf(NOTES_KIND, values, 'archiveKey')).toBeNull();
  });

  it('reads a time as people write it', () => {
    expect([durationOf('30s'), durationOf('5 m'), durationOf('2d'), durationOf('PT1M30S')]).toEqual([
      'PT30S',
      'PT5M',
      'P2D',
      'PT1M30S',
    ]);
    expect([durationWords('PT30S'), durationWords('P2D'), durationWords('PT1M30S')]).toEqual(['30s', '2d', 'PT1M30S']);
  });
});
