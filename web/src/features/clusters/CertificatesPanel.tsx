import { useCallback, useMemo, useState } from 'react';
import { Button, Modal, Stack, Text } from '@mantine/core';

import { ApiError } from '../../kernel/api/request.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { certificateColumns } from './certificateColumns.tsx';
import { CertificateForm } from './CertificateForm.tsx';
import { useCertificates, useDeleteCertificate, type CertificateView } from './certificates.ts';

const DELETE: ActionVerb = { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };

/** The certificates connections to brokers use, uploaded here or configured on the server. */
export function CertificatesPanel() {
  const certificates = useCertificates();
  const remove = useDeleteCertificate();
  const { can, loading } = useCan();
  const mayRead = loading || can('cluster:write');
  const [editing, setEditing] = useState<CertificateView | 'new' | null>(null);
  const [deleting, setDeleting] = useState<CertificateView | null>(null);

  const { reset } = remove;
  const askDelete = useCallback(
    (c: CertificateView) => {
      reset();
      setDeleting(c);
    },
    [reset],
  );
  const read = certificates.dataUpdatedAt;
  const columns = useMemo(() => certificateColumns(read, setEditing, askDelete), [read, askDelete]);
  const rows = certificates.data ?? [];
  const add = <Button onClick={() => setEditing('new')}>Add certificate</Button>;

  return (
    <Section title="Certificates" description="Whom broker connections trust, and who they are.">
      <DataTable
        variant="static"
        label="Certificates"
        storageKey="clusters.certificates"
        columns={columns}
        data={rows}
        rowKey={(c) => c.name}
        height={{ maxRows: 12 }}
        toolbar={{
          end: certificates.data ? (
            <Text size="sm" c="dimmed">
              {rows.length} certificate{rows.length === 1 ? '' : 's'}
            </Text>
          ) : undefined,
          primary: mayRead ? add : undefined,
        }}
        loading={mayRead && certificates.isPending}
        error={
          mayRead ? (
            certificates.isError && (
              <ErrorState error={certificates.error} onRetry={() => void certificates.refetch()} />
            )
          ) : (
            <ErrorState error={new ApiError(403, { permission: 'cluster:write' })} />
          )
        }
        empty={
          <EmptyState
            kind="empty"
            title="No certificates yet"
            description="Add one for brokers with a private authority, or that ask for a client certificate."
            action={add}
          />
        }
      />

      <Modal
        opened={editing !== null}
        onClose={() => setEditing(null)}
        title={editing === 'new' ? 'Add certificate' : `Replace "${editing?.name ?? ''}"`}
        size="lg"
      >
        {editing === null ? null : (
          <CertificateForm
            key={editing === 'new' ? 'new' : editing.name}
            certificate={editing === 'new' ? null : editing}
            onDone={() => setEditing(null)}
          />
        )}
      </Modal>

      <ConfirmDialog
        opened={deleting !== null}
        onClose={() => setDeleting(null)}
        title="Delete certificate"
        consequence={
          <Stack gap="xs">
            <span>
              <strong>{deleting?.name}</strong> and its private key are removed. This cannot be undone.
            </span>
            {remove.isError ? <ErrorState variant="inline" error={remove.error} /> : null}
          </Stack>
        }
        confirmLabel="Delete certificate"
        tone="danger"
        pending={remove.isPending}
        onConfirm={() =>
          deleting?.id &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              notify.succeeded({ action: DELETE, subject: `certificate ${deleting.name}` });
              setDeleting(null);
            },
          })
        }
      />
    </Section>
  );
}
