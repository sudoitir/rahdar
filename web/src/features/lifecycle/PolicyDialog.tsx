import { Button, Checkbox, Modal, NumberInput, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { DialogActions } from '../../ui/DialogActions.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify } from '../../ui/notify.ts';
import { usePreview, useUpdatePolicy, type PreviewResponse, type StoreView } from './api.ts';
import { bytes, count, quotaUnit, retentionWords } from './words.ts';

const DURATION = /^\d+[dhm]$/;

const SAVE = { verb: 'Save', past: 'Saved', progressive: 'Saving' } as const;

/** A number field's value: a number, or the empty string when the operator cleared it. */
type Figure = number | string;

const isWhole = (value: Figure): value is number => typeof value === 'number' && Number.isInteger(value);

function quotaProblem(quota: Figure): string | null {
  return isWhole(quota) && quota >= 0 ? null : 'Enter 0, or the quota as a whole number.';
}

function warnProblem(warn: Figure): string | null {
  return isWhole(warn) && warn >= 1 && warn <= 100 ? null : 'Enter a whole number from 1 to 100.';
}

/**
 * One store's policy. Each field is checked on blur, with its message beside it; the retention is
 * also checked against the store's bounds on the server by Preview or Save, which names the allowed
 * range when it refuses. Saving with a field wrong moves focus to the first one that is.
 */
export function PolicyDialog({ store, onClose }: Readonly<{ store: StoreView | null; onClose: () => void }>) {
  return (
    <Modal
      opened={store !== null}
      onClose={onClose}
      title={store ? `${store.label} policy` : ''}
      closeButtonProps={{ 'aria-label': 'Close the policy dialog' }}
    >
      {store && <PolicyForm key={store.id} store={store} onClose={onClose} />}
    </Modal>
  );
}

/** The finite retention the field starts on: the store's own, or, when it keeps forever, the default (or the minimum). */
function initialRetention(store: StoreView): string {
  if (store.retention !== 'forever') return store.retention;
  return store.defaultRetention === 'forever' ? store.minRetention : store.defaultRetention;
}

/** What a quota of `quota` would have the next run do, when the store is over it or its size is unknown. */
function overQuota(store: StoreView, quota: Figure): string | null {
  if (!isWhole(quota) || quota <= 0) return null;
  const inBytes = store.quotaUnit === 'BYTES';
  const used = inBytes ? store.bytes : store.rows;
  if (used == null) return 'The size could not be read, so how much the next run would remove is unknown.';
  const excess = used - quota * (inBytes ? 1024 * 1024 : 1000);
  if (excess <= 0) return null;
  const over = inBytes ? bytes(excess) : `${count(excess)} rows`;
  const kept = inBytes ? ` The last ${retentionWords(store.minRetention)} always stays.` : '';
  return `Over quota by ${over}. The next run removes the oldest data.${kept}`;
}

/** The records old enough to go that stay. Who may not know of legal holds gets neither their number nor the reason. */
function heldText({ heldRows: rows, heldRowsAtLeast: atLeast, keptLonger }: PreviewResponse): string {
  if (rows == null) return keptLonger ? ' Some records may be kept longer.' : '';
  if (rows === 0) return atLeast ? ' How many more are held and stay is not known.' : '';
  return ` ${atLeast ? 'At least ' : ''}${count(rows)} more ${rows === 1 ? 'is' : 'are'} held and ${rows === 1 ? 'stays' : 'stay'}.`;
}

function PolicyForm({ store, onClose }: Readonly<{ store: StoreView; onClose: () => void }>) {
  const foreverAllowed = store.maxRetention === 'forever';
  const preview = usePreview();
  const update = useUpdatePolicy();
  const form = useForm<{ forever: boolean; retention: string; quota: Figure; warn: Figure; trims: boolean }>({
    initialValues: {
      forever: store.retention === 'forever',
      retention: initialRetention(store),
      quota: store.quota,
      warn: store.quotaWarnPercent,
      trims: store.quotaTrims === true,
    },
    validateInputOnBlur: true,
    validate: {
      retention: (v, values) =>
        values.forever || DURATION.test(v.trim()) ? null : 'Use a number and a unit: 30d, 72h or 90m.',
      quota: quotaProblem,
      warn: warnProblem,
    },
    // A preview describes the retention it was run with, not the one typed since.
    onValuesChange: () => preview.reset(),
  });
  const { forever, retention } = form.values;

  const value = forever ? 'forever' : retention.trim();
  const range = `${retentionWords(store.minRetention)} to ${retentionWords(store.maxRetention)}`;

  const canTrim = store.quotaTrims != null;
  const effect = form.values.trims ? overQuota(store, form.values.quota) : null;

  const save = form.onSubmit(({ quota, warn, trims }) => {
    if (!isWhole(quota) || !isWhole(warn)) return;
    update.mutate(
      {
        id: store.id,
        body: { retention: value, quota, quotaWarnPercent: warn, ...(canTrim ? { quotaTrims: trims } : {}) },
      },
      {
        onSuccess: () => {
          notify.succeeded({ action: SAVE, subject: `the ${store.label} policy` });
          onClose();
        },
      },
    );
  }, focusFirstInvalid(form.getInputNode));

  const runPreview = () => {
    if (form.validateField('retention').hasError) {
      form.getInputNode('retention')?.focus();
      return;
    }
    preview.mutate({ id: store.id, retention: value });
  };

  return (
    <form noValidate onSubmit={save}>
      <Stack gap="sm">
        <Text size="sm" c="dimmed">
          Allowed: {range}. Default: {retentionWords(store.defaultRetention)}.
        </Text>
        {foreverAllowed && (
          <Checkbox
            label="Keep everything (no purge)"
            {...form.getInputProps('forever', { type: 'checkbox' })}
            onChange={(e) => {
              form.setFieldValue('forever', e.currentTarget.checked);
              form.clearFieldError('retention');
            }}
          />
        )}
        <TextInput
          label="Retention"
          description="Data older than this is purged by the next housekeeping run."
          {...form.getInputProps('retention')}
          disabled={forever}
        />
        <NumberInput
          label={`Quota (${quotaUnit(store)})`}
          description={canTrim ? '0 means no quota.' : '0 means no quota. This quota only warns.'}
          min={0}
          clampBehavior="none"
          allowDecimal={false}
          {...form.getInputProps('quota')}
        />
        {canTrim && (
          <Checkbox
            label="Remove the oldest data when over quota"
            {...form.getInputProps('trims', { type: 'checkbox' })}
          />
        )}
        <div aria-live="polite">{effect && <Text size="sm">{effect}</Text>}</div>
        <NumberInput
          label="Warn at (% of quota)"
          min={1}
          max={100}
          clampBehavior="none"
          allowDecimal={false}
          {...form.getInputProps('warn')}
        />

        <div aria-live="polite">
          {preview.data && (
            <Text size="sm">
              <strong>Preview.</strong>{' '}
              {value === 'forever'
                ? 'Nothing would be purged.'
                : `The next purge would remove about ${count(preview.data.rows)} rows (${bytes(preview.data.bytes)}).`}
              {heldText(preview.data)}
            </Text>
          )}
        </div>
        {preview.error && <ErrorState variant="inline" error={preview.error} />}
        {update.error && <ErrorState variant="inline" error={update.error} />}

        <DialogActions>
          <Button variant="default" loading={preview.isPending} onClick={runPreview}>
            Preview
          </Button>
          <Button type="submit" loading={update.isPending}>
            Save
          </Button>
        </DialogActions>
      </Stack>
    </form>
  );
}
