import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { holding } from '../../test/access.ts';
import { holdButton } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { commonName, validity } from './certificates.ts';
import { CertificatesPanel } from './CertificatesPanel.tsx';

const LIST = '*/api/v1/certificates';

function certificate(over: Record<string, unknown> = {}) {
  return {
    id: 'c1',
    name: 'brokers',
    authorities: [
      {
        subject: 'CN=Internal CA,O=Shop',
        issuer: 'CN=Internal CA',
        expiresAt: '2099-01-01T00:00:00Z',
        fingerprint: 'ab',
      },
    ],
    client: null,
    expiresAt: '2099-01-01T00:00:00Z',
    updatedAt: '2026-12-01T00:00:00Z',
    clusters: ['orders'],
    ...over,
  };
}

describe('CertificatesPanel', () => {
  beforeEach(() => server.use(holding('cluster:write')));

  it('says whom each trusts, its state and who uses it, and leaves a configured one alone', async () => {
    server.use(
      http.get(LIST, () =>
        HttpResponse.json(
          paged([
            certificate({ expiresAt: '2020-01-01T00:00:00Z' }),
            certificate({ id: null, name: 'configured', authorities: [], expiresAt: null, clusters: [] }),
          ]),
        ),
      ),
    );
    renderWithProviders(<CertificatesPanel />);

    expect(await screen.findByText('Internal CA')).toBeInTheDocument();
    expect(screen.getByText('Expired 1 Jan 2020')).toBeInTheDocument();
    expect(screen.getByText('orders')).toBeInTheDocument();
    expect(screen.getByText('Set on the server')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: /^Replace / })).toHaveLength(1);
  });

  it('asks for a key with a client certificate, then sends what was given', async () => {
    let sent: unknown;
    server.use(
      http.get(LIST, () => HttpResponse.json(paged([]))),
      http.post(LIST, async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(certificate(), { status: 201 });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<CertificatesPanel />);

    await user.click((await screen.findAllByRole('button', { name: 'Add certificate' }))[0]);
    const dialog = await screen.findByRole('dialog', { name: 'Add certificate' });
    await user.type(within(dialog).getByRole('textbox', { name: 'Name' }), 'brokers');
    await user.type(within(dialog).getByRole('textbox', { name: 'Client certificate' }), 'cert');
    await user.click(within(dialog).getByRole('button', { name: 'Add certificate' }));
    expect(await within(dialog).findByText("Give the certificate's private key.")).toBeInTheDocument();
    expect(sent).toBeUndefined();

    await user.type(within(dialog).getByRole('textbox', { name: 'Private key' }), 'pem');
    await user.click(within(dialog).getByRole('button', { name: 'Add certificate' }));
    await expect
      .poll(() => sent)
      .toEqual({
        name: 'brokers',
        authorities: null,
        clientCertificate: 'cert',
        privateKey: 'pem',
        privateKeyPassword: null,
      });
  });

  it('says why one that is in use stays', async () => {
    server.use(
      http.get(LIST, () => HttpResponse.json(paged([certificate()]))),
      http.delete('*/api/v1/certificates/c1', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar.dev/problems/certificate-in-use',
            title: 'Conflict',
            status: 409,
            detail: 'The certificate is used by orders.',
          },
          { status: 409 },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<CertificatesPanel />);

    await user.click(await screen.findByRole('button', { name: 'Delete brokers' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete certificate' });
    await holdButton(within(dialog).getByRole('button', { name: 'Delete certificate' }));
    expect(await within(dialog).findByText(/is used by orders/)).toBeInTheDocument();
  });
});

describe('a certificate in words', () => {
  it('warns a month before its end', () => {
    const now = Date.parse('2026-12-01T00:00:00Z');
    expect(validity('2027-06-01T00:00:00Z', now)).toBe('Valid');
    expect(validity('2026-12-20T00:00:00Z', now)).toBe('Ends soon');
    expect(validity('2026-11-30T00:00:00Z', now)).toBe('Expired');
    expect(validity(null, now)).toBe('Unknown');
  });

  it('goes by the common name', () => {
    expect(commonName('CN=Shop\\, Inc,O=Shop')).toBe('Shop, Inc');
    expect(commonName('OU=Brokers,O=Shop')).toBe('OU=Brokers,O=Shop');
  });
});
