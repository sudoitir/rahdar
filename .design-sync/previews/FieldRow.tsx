import { FieldRow, TextInput, NumberInput } from 'rahdar-web';

export const Pair = () => (
  <FieldRow>
    <TextInput label="Username" defaultValue="operator" />
    <TextInput label="Password" type="password" placeholder="Choose a password" />
  </FieldRow>
);

export const WithError = () => (
  <FieldRow>
    <NumberInput label="Max consumers" defaultValue={8} />
    <NumberInput label="Min consumers" defaultValue={12} error="Must not exceed max consumers" />
  </FieldRow>
);
