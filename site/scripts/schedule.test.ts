import assert from 'node:assert/strict';
import { test } from 'node:test';
import { dateLine, dayOf, isScheduled, notBefore, scheduledPaths, scheduleProblems, todayFrom, type Post } from './schedule.ts';

const post = (path: string, date: string, body = ''): Post => ({ path, text: `---\ntitle: x\ndate: ${date}\n---\n\n${body}\n` });

test('today is the UTC day, whatever the clock of the machine says', () => {
  assert.equal(todayFrom({}, new Date('2026-12-28T23:59:59.999Z')), '2026-12-28');
  assert.equal(todayFrom({}, new Date('2026-12-29T00:00:00Z')), '2026-12-29');
  assert.equal(todayFrom({}, new Date('2026-12-29T02:00:00+03:30')), '2026-12-28');
});

test('SITE_TODAY replaces it, and a value that is no day is refused', () => {
  const now = new Date('2026-12-24T10:00:00Z');
  assert.equal(todayFrom({ SITE_TODAY: '2027-01-05' }, now), '2027-01-05');
  assert.equal(todayFrom({ SITE_TODAY: 'all' }, now), 'all');
  assert.equal(todayFrom({ SITE_TODAY: '' }, now), '2026-12-24');
  for (const bad of ['tomorrow', '2026-1-5', '2026-02-30', '2026-12-29T00:00:00Z']) {
    assert.throws(() => todayFrom({ SITE_TODAY: bad }, now), /SITE_TODAY/, bad);
  }
});

test('a post is out on its day, not the day before', () => {
  assert.equal(isScheduled('2026-12-29', '2026-12-28'), true);
  assert.equal(isScheduled('2026-12-29', '2026-12-29'), false);
  assert.equal(isScheduled('2026-12-29', '2026-12-30'), false);
  assert.equal(isScheduled('2027-01-01', '2026-12-31'), true);
  assert.equal(isScheduled('2028-02-29', '2028-02-28'), true);
  assert.equal(isScheduled('2999-01-01', 'all'), false);
});

test('a date reads the same as text and as the Date YAML makes of it', () => {
  assert.equal(dayOf(new Date('2026-12-29T00:00:00Z')), '2026-12-29');
  assert.equal(dayOf('2026-12-29'), '2026-12-29');
});

test('a date nobody can read is an error, never published', () => {
  for (const bad of [undefined, '', 'soon', '2026-13-01', '2026-02-29', '29-12-2026', '2026-12-29 10:00', new Date('x')]) {
    assert.throws(() => isScheduled(bad, 'all'), /date is/);
  }
  assert.throws(() => scheduledPaths([post('fa/blog/a.md', 'soon')], '2026-12-24'), /fa\/blog\/a\.md: date is "soon"/);
});

test('the date comes from the frontmatter only, quoted or not', () => {
  assert.equal(dateLine('---\ndate: "2026-12-29"\n---\n'), '2026-12-29');
  assert.equal(dateLine('---\r\ndate: 2026-12-29\r\n---\r\n'), '2026-12-29');
  assert.equal(dateLine('---\ndate: 2026-12-29 # a Tuesday\n---\n'), '2026-12-29');
  assert.equal(dateLine('---\ntitle: x\n---\n\ndate: 2026-12-29\n'), undefined);
});

test('scheduledPaths names the posts of every language that are not out', () => {
  const posts = [post('blog/a.md', '2026-12-24'), post('blog/b.md', '2026-12-29'), post('fa/blog/b.md', '2026-12-29'), post('zh/blog/b.md', '2026-12-29')];
  assert.deepEqual(scheduledPaths(posts, '2026-12-24'), ['blog/b.md', 'fa/blog/b.md', 'zh/blog/b.md']);
  assert.deepEqual(scheduledPaths(posts, '2026-12-29'), []);
  assert.deepEqual(scheduledPaths(posts, 'all'), []);
});

test('the languages of a post must come out on the same day', () => {
  assert.deepEqual(scheduleProblems([post('blog/a.md', '2026-12-29'), post('fa/blog/a.md', '2026-12-29')], '2026-12-24'), []);
  assert.match(scheduleProblems([post('blog/a.md', '2026-12-29'), post('fa/blog/a.md', '2026-12-30')], '2026-12-24').join(), /fa\/blog\/a\.md: date is 2026-12-30/);
});

test('a post must not link to one that comes out after it, however the link is written', () => {
  const later = post('blog/kafka-lag.md', '2027-01-05');
  for (const link of [
    '[x](/blog/kafka-lag)',
    '[x](/blog/kafka-lag#why)',
    '[x](https://rahdar.dev/blog/kafka-lag)',
    '[x](./kafka-lag.md)',
    '[x](kafka-lag)',
    '<a href="/fa/blog/kafka-lag">x</a>',
    '[x]: /blog/kafka-lag',
  ]) {
    assert.match(scheduleProblems([post('blog/a.md', '2026-12-29', link), later], '2026-12-24').join(), /links to kafka-lag, which is out on 2027-01-05/, link);
  }
  assert.deepEqual(scheduleProblems([post('blog/a.md', '2027-01-05', '[x](/blog/kafka-lag)'), later], '2026-12-24'), []);
  assert.deepEqual(scheduleProblems([post('blog/a.md', '2026-12-29', '[x](/blog/kafka-lag-is-an-estimate) kafka-lag'), later], '2026-12-24'), []);
});

test('an older post may link to one that is out by now', () => {
  const posts = [post('blog/a.md', '2026-12-07', '[x](/blog/b)'), post('blog/b.md', '2026-12-21')];
  assert.deepEqual(scheduleProblems(posts, '2026-12-21'), []);
  assert.match(scheduleProblems(posts, '2026-12-20').join(), /links to b/);
});

test('a post is never modified before its day', () => {
  const day = Date.UTC(2026, 11, 29);
  assert.equal(notBefore(Date.UTC(2026, 11, 24, 9), '2026-12-29'), day);
  assert.equal(notBefore(Date.UTC(2026, 11, 30), '2026-12-29'), Date.UTC(2026, 11, 30));
});
