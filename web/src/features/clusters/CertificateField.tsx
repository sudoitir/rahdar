import { Autocomplete, type AutocompleteProps } from '@mantine/core';

import { useCertificates } from './certificates.ts';

/** The certificate a connection uses: one of those known, or a name typed by someone who may not list them. */
export function CertificateField(props: Readonly<AutocompleteProps>) {
  const certificates = useCertificates();
  return (
    <Autocomplete
      label="Certificate"
      description="Optional. One from Administration, or an SSL bundle of the server's configuration."
      data={certificates.data?.map((c) => c.name) ?? []}
      {...props}
    />
  );
}
