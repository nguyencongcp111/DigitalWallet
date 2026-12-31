import type { ReactNode } from 'react';
import { formatAmountInput, money, parseAmount } from '../utils/format';
import { amountSize } from '../utils/tx';

export function AmountInput({ label, text, onText, error, hint, quick }: {
  label: string; text: string; onText: (text: string) => void; error: string | null; hint: ReactNode; quick: number[];
}) {
  const amount = parseAmount(text);
  return (
    <div className="amount">
      <label className="amount-field" data-size={amountSize(`${text} ₫`)}>
        <span>{label}</span>
        <span className="amount-line">
          <span className="amount-fit" data-text={text || '0'}>
            <input value={text} onChange={(e) => onText(formatAmountInput(e.target.value))} inputMode="numeric" autoComplete="off" maxLength={15}
              placeholder="0" size={1} autoFocus required aria-invalid={!!error} aria-describedby="amount-note" />
          </span>
          <span aria-hidden="true">₫</span>
        </span>
      </label>
      <p id="amount-note" className={error ? 'field-error' : 'field-hint'} role="status">{error ?? hint}</p>
      <div className="amount-quick" role="group" aria-label="Chọn nhanh số tiền">
        {quick.map((v) => (
          <button type="button" key={v} aria-pressed={amount === v} aria-label={money(v)} onClick={() => onText(formatAmountInput(String(v)))}>
            {formatAmountInput(String(v))}
          </button>
        ))}
      </div>
    </div>
  );
}
