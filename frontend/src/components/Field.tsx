import type { ReactNode } from 'react';

interface FieldProps {
  label: string;
  /** A validation message from the server for this field, if any. */
  error?: string;
  help?: string;
  /** The input itself. Wrapping it in the label ties the two together without generating ids. */
  children: ReactNode;
}

export function Field({ label, error, help, children }: FieldProps) {
  return (
    <label className={`field${error ? ' field--invalid' : ''}`}>
      <span className="field__label">{label}</span>
      {children}
      {help && !error && <span className="field__help">{help}</span>}
      {error && <span className="field__error">{error}</span>}
    </label>
  );
}
