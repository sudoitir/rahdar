/**
 * The site's security.txt (RFC 9116), written at build time so its Expires date always lies ahead: each deploy
 * renews it for 180 days, well inside the RFC's advice of less than a year. The contact is the repository's private
 * vulnerability reporting, the same one SECURITY.md names.
 */
export const SECURITY_TXT_DAYS = 180;

export function securityTxt(now: Date, origin: string): string {
  const expires = new Date(now.getTime() + SECURITY_TXT_DAYS * 24 * 60 * 60 * 1000);
  expires.setUTCMilliseconds(0);
  return [
    'Contact: https://github.com/sudoitir/rahdar/security/advisories/new',
    `Expires: ${expires.toISOString().replace('.000Z', 'Z')}`,
    'Policy: https://github.com/sudoitir/rahdar/security/policy',
    'Preferred-Languages: en',
    `Canonical: ${origin.replace(/\/$/, '')}/.well-known/security.txt`,
    '',
  ].join('\n');
}

/** What is wrong with a security.txt read back from the build, or nothing. */
export function securityTxtProblems(text: string, now: Date): string[] {
  const problems: string[] = [];
  const field = (name: string) => new RegExp(`^${name}: (.+)$`, 'm').exec(text)?.[1];
  if (!field('Contact')) problems.push('security.txt has no Contact');
  const expires = field('Expires');
  if (!expires) problems.push('security.txt has no Expires');
  else if (!(new Date(expires).getTime() > now.getTime())) problems.push(`security.txt expired at ${expires}`);
  if (!field('Canonical')) problems.push('security.txt has no Canonical');
  return problems;
}
